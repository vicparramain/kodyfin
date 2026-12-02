"""kodyfin.padmaps: PlayStation pads' button maps for Kodi on Android, named and read as peripheral.joystick
22.0.12 does, numbered as Kodi 22's Android driver numbers a pad (AndroidJoystickState.cpp), each console's
controller with the features its layout.xml names (the controller topology project). The dumpsys text is
invented, in Android 14's format."""

import os
import sys
import time
import xml.etree.ElementTree as ET

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "addons", "script.module.kodyfin", "lib"))

from kodyfin import padmaps  # noqa: E402

# Each console's features (game.controller.*/resources/layout.xml)
DPAD = {"up", "right", "down", "left"}
PS = DPAD | {"circle", "cross", "triangle", "square", "start", "select", "leftbumper", "rightbumper",
             "lefttrigger", "righttrigger"}
FEATURES = {
    "game.controller.nes": DPAD | {"a", "b", "start", "select"},
    "game.controller.snes": DPAD | {"a", "b", "x", "y", "start", "select", "leftbumper", "rightbumper"},
    "game.controller.n64": DPAD | {"a", "b", "cup", "cright", "cdown", "cleft", "start", "leftbumper",
                                   "rightbumper", "z", "analogstick", "motor"},
    "game.controller.gameboy": DPAD | {"a", "b", "start", "select"},
    "game.controller.gba": DPAD | {"a", "b", "start", "select", "leftbumper", "rightbumper"},
    "game.controller.genesis.3button": DPAD | {"a", "b", "c", "start", "mode"},
    "game.controller.genesis.6button": DPAD | {"a", "b", "c", "x", "y", "z", "start", "mode"},
    "game.controller.ps.gamepad": PS,
    "game.controller.ps.dualanalog": PS | {"analog", "l3", "r3", "leftstick", "rightstick"},
    "game.controller.ps.dualshock": PS | {"analog", "l3", "r3", "leftstick", "rightstick", "strongmotor",
                                          "weakmotor"},
    "game.controller.pce": DPAD | {"i", "ii", "iii", "iv", "v", "vi", "select", "run", "mode"},
    "game.controller.ngp": DPAD | {"a", "b", "option"},
    "game.controller.ws": {"a", "b", "start", "xup", "xright", "xdown", "xleft", "yup", "yright", "ydown", "yleft"},
    "game.controller.vb": {"a", "b", "start", "select", "leftup", "leftright", "leftdown", "leftleft", "rightup",
                           "rightright", "rightdown", "rightleft", "leftbumper", "rightbumper"},
    "game.controller.atari.lynx": DPAD | {"a", "b", "option1", "option2", "pause"},
    "game.controller.atari.2600": DPAD | {"fire", "select", "reset", "color", "bw", "leftdifficultya",
                                          "leftdifficultyb", "rightdifficultya", "rightdifficultyb"},
}
STICKS = {"analogstick", "leftstick", "rightstick"}

# A map as Kodi makes it for a DualSense whose touchpad Android listed first (its X and Y at 0 and 1), as
# peripheral.joystick writes it: the default controller alone
KODI_MAP = """<?xml version="1.0" encoding="UTF-8"?>
<buttonmap>
    <device name="DualSense Wireless Controller" provider="android" vid="054C" pid="0CE6" buttoncount="13" axiscount="8">
        <configuration>
            <appearance id="game.controller.ps.dualanalog"/>
            <button index="9" ignore="true"/>
            <button index="10" ignore="true"/>
        </configuration>
        <controller id="game.controller.default">
            <feature name="a" button="0"/>
            <feature name="b" button="1"/>
            <feature name="back" button="4"/>
            <feature name="down" axis="+2"/>
            <feature name="guide" button="5"/>
            <feature name="left" axis="-3"/>
            <feature name="leftbumper" button="7"/>
            <feature name="leftstick">
                <up axis="-1"/>
                <down axis="+1"/>
                <right axis="+0"/>
                <left axis="-0"/>
            </feature>
            <feature name="leftthumb" button="11"/>
            <feature name="lefttrigger" axis="+7"/>
            <feature name="right" axis="+3"/>
            <feature name="rightbumper" button="8"/>
            <feature name="rightstick">
                <up axis="-5"/>
                <down axis="+5"/>
                <right axis="+6"/>
                <left axis="-6"/>
            </feature>
            <feature name="rightthumb" button="12"/>
            <feature name="righttrigger" axis="+4"/>
            <feature name="start" button="6"/>
            <feature name="up" axis="-2"/>
            <feature name="x" button="2"/>
            <feature name="y" button="3"/>
        </controller>
    </device>
</buttonmap>
"""
REMOTE_MAP = """<?xml version="1.0" encoding="UTF-8"?>
<buttonmap>
    <device name="virtual-remote" provider="android" vid="18D1" pid="0100" buttoncount="13">
        <configuration>
            <appearance id="game.controller.remote"/>
        </configuration>
    </device>
</buttonmap>
"""
DUMPSYS = """Input Reader State (Nums of external devices: 2):
  Device 3: virtual-remote
    Generation: 4
    Sources: KEYBOARD | DPAD
  Device 8: DualSense Wireless Controller
    EventHub Devices: [ 8 9 10 ]
    Generation: 27
    IsExternal: true
    Sources: KEYBOARD | DPAD | GAMEPAD | JOYSTICK | MOUSE | TOUCHPAD
    KeyboardType: 1
    ControllerNum: 1
    Motion Ranges:
      X: source=MOUSE, min=0.000, max=1919.000, flat=0.000, fuzz=0.000, resolution=0.000
      Y: source=MOUSE, min=0.000, max=1079.000, flat=0.000, fuzz=0.000, resolution=0.000
      PRESSURE: source=MOUSE, min=0.000, max=1.000, flat=0.000, fuzz=0.000, resolution=0.000
      HAT_Y: source=JOYSTICK, min=-1.000, max=1.000, flat=0.000, fuzz=0.000, resolution=0.000
      HAT_X: source=JOYSTICK, min=-1.000, max=1.000, flat=0.000, fuzz=0.000, resolution=0.000
      RTRIGGER: source=JOYSTICK, min=0.000, max=1.000, flat=0.000, fuzz=0.000, resolution=0.000
      GAS: source=JOYSTICK, min=0.000, max=1.000, flat=0.000, fuzz=0.000, resolution=0.000
      RZ: source=JOYSTICK, min=-1.000, max=1.000, flat=0.016, fuzz=0.000, resolution=0.000
      Z: source=JOYSTICK, min=-1.000, max=1.000, flat=0.016, fuzz=0.000, resolution=0.000
      LTRIGGER: source=JOYSTICK, min=0.000, max=1.000, flat=0.000, fuzz=0.000, resolution=0.000
      BRAKE: source=JOYSTICK, min=0.000, max=1.000, flat=0.000, fuzz=0.000, resolution=0.000
      Y: source=JOYSTICK, min=-1.000, max=1.000, flat=0.016, fuzz=0.000, resolution=0.000
      X: source=JOYSTICK, min=-1.000, max=1.000, flat=0.016, fuzz=0.000, resolution=0.000
    Keyboard Input Mapper:
      Parameters:
  Device 9: Gboard
"""


def primitives(features):
    found = []
    for value in features.values():
        found += list(value.values()) if isinstance(value, dict) else [value]
    return found


def test_file_names_follow_peripheral_joystick():
    assert [name for name, _ in padmaps.static_maps()] == [
        "DualSense_Wireless_Controller_v054C_p0CE6_13b_8a.xml",
        "Sony_Interactive_Entertainment_DualSense_Wireless__v054C_p0CE6_13b_8a.xml",
        "DualSense_Edge_Wireless_Controller_v054C_p0DF2_13b_8a.xml",
        "Sony_Interactive_Entertainment_DualSense_Edge_Wire_v054C_p0DF2_13b_8a.xml",
        "Wireless_Controller_v054C_p09CC_13b_8a.xml",
        "Sony_Interactive_Entertainment_Wireless_Controller_v054C_p09CC_13b_8a.xml",
        "Wireless_Controller_v054C_p05C4_13b_8a.xml",
        "Sony_Computer_Entertainment_Wireless_Controller_v054C_p05C4_13b_8a.xml"]
    # peripheral.joystick's own files: a name's other bytes as _, the TV's remote with no axes
    assert padmaps.file_name("Microsoft Microsoft® Nano Transceiver v2.0", 0x045E, 0x0800, 9, 2) == \
        "Microsoft_Microsoft___Nano_Transceiver_v2.0_v045E_p0800_9b_2a.xml"
    assert padmaps.file_name("virtual-search", 0x18D1, 0x0100, 12, 0) == "virtual-search_v18D1_p0100_12b.xml"
    # a kernel without hid-playstation: the touchpad's click is a 14th button
    fallback = padmaps.static_maps(buttons=padmaps.BUTTONS + ("BUTTON_1",))
    assert fallback[0][0] == "DualSense_Wireless_Controller_v054C_p0CE6_14b_8a.xml"


def test_kodi_numbers_a_playstation_pad_as_its_android_driver():
    features, ignored, look = padmaps.kodi_default()
    buttons = {name: int(value[1]) for name, value in features.items() if isinstance(value, tuple)
               and value[0] == "button"}
    assert buttons == {"a": 0, "b": 1, "x": 2, "y": 3, "back": 4, "guide": 5, "start": 6, "leftbumper": 7,
                       "rightbumper": 8, "leftthumb": 11, "rightthumb": 12}
    assert ignored == [9, 10] and look == "game.controller.ps.dualanalog"  # L2 and R2 under their axes
    axes = list(padmaps.AXES)
    assert features["up"] == ("axis", "-{}".format(axes.index("HAT_Y")))
    assert features["right"] == ("axis", "+{}".format(axes.index("HAT_X")))
    assert features["lefttrigger"] == ("axis", "+{}".format(axes.index("LTRIGGER")))
    assert features["rightstick"]["left"] == ("axis", "-{}".format(axes.index("Z")))
    # the axes go by Android's order, whatever it is: GAS and BRAKE are the triggers' own axis
    sorted_features, _, _ = padmaps.kodi_default(axes=("X", "Y", "LTRIGGER", "BRAKE", "Z", "RZ", "RTRIGGER",
                                                       "GAS", "HAT_X", "HAT_Y"))
    assert sorted_features["leftstick"] == {"up": ("axis", "-1"), "down": ("axis", "+1"), "right": ("axis", "+0"),
                                            "left": ("axis", "-0")}
    assert sorted_features["righttrigger"] == ("axis", "+5") and sorted_features["down"] == ("axis", "+7")


def test_each_console_takes_its_own_features_once_by_position():
    default = padmaps.kodi_default()[0]
    consoles = padmaps.consoles_from(default)
    assert set(consoles) == set(FEATURES)
    for controller, features in consoles.items():
        assert set(features) <= FEATURES[controller], controller
        assert all(isinstance(value, dict) == (name in STICKS) for name, value in features.items()), controller
        found = primitives(features)
        assert len(found) == len(set(found)), controller  # peripheral.joystick keeps one feature a primitive
    cross, circle, square, triangle = (default[name] for name in ("a", "b", "x", "y"))
    # board 144: on a Super Nintendo Cross is B, Circle A, Square Y, Triangle X
    assert [consoles["game.controller.snes"][name] for name in ("b", "a", "y", "x")] == [cross, circle, square,
                                                                                         triangle]
    assert [consoles["game.controller.nes"][name] for name in ("b", "a")] == [cross, circle]
    assert [consoles["game.controller.genesis.3button"][name] for name in ("a", "b", "c")] == [square, cross,
                                                                                               circle]
    assert consoles["game.controller.n64"]["z"] == default["lefttrigger"]
    assert consoles["game.controller.n64"]["cup"] == default["rightstick"]["up"]
    assert consoles["game.controller.ps.dualanalog"]["cross"] == cross
    assert [consoles["game.controller.pce"][name] for name in ("ii", "i")] == [cross, circle]


def test_the_whole_maps_describe_each_pad_and_are_kodyfins():
    for name, text in padmaps.static_maps():
        root = ET.fromstring(text.encode("utf-8"))
        device = root.find("device")
        found = padmaps.read_map(text)
        pad = padmaps.pad_of(found)
        assert pad is not None and device.get("name") in pad.names
        assert (device.get("buttoncount"), device.get("axiscount")) == ("13", "8")
        assert [button.get("index") for button in device.find("configuration").findall("button")] == ["9", "10"]
        assert set(found.controllers) == {padmaps.DEFAULT} | set(FEATURES)
        assert padmaps.MARK in text[:200]
        assert padmaps.ready(text) == pad.label and padmaps.complete(text) is None
        assert padmaps.file_name(device.get("name"), pad.vid, pad.pid, 13, 8) == name


def test_kodis_own_map_gets_each_console_from_its_own_numbers():
    fuller = padmaps.complete(KODI_MAP)
    marker = '        <controller id="game.controller.atari.2600">'
    assert fuller.startswith(KODI_MAP[:KODI_MAP.index("    </device>")]) and marker in fuller
    assert fuller.endswith("    </device>\n</buttonmap>\n")
    found = padmaps.read_map(fuller)
    assert found.controllers[padmaps.DEFAULT] == padmaps.read_map(KODI_MAP).controllers[padmaps.DEFAULT]
    snes, n64 = found.controllers["game.controller.snes"], found.controllers["game.controller.n64"]
    assert snes["b"] == ("button", "0") and snes["up"] == ("axis", "-2")  # the map's own D-pad
    assert n64["analogstick"]["right"] == ("axis", "+0") and n64["z"] == ("axis", "+7")
    assert padmaps.ready(fuller) == "DualSense" and padmaps.complete(fuller) is None
    assert padmaps.ready(KODI_MAP) == ""  # the default controller alone: not ready yet


def test_a_map_the_user_made_or_no_playstation_pads_stays_as_it_is():
    users = KODI_MAP.replace("    </device>", '        <controller id="game.controller.snes">\n'
                                              '            <feature name="a" button="0"/>\n'
                                              '        </controller>\n    </device>')
    assert padmaps.complete(users) is None
    assert padmaps.complete(REMOTE_MAP) is None and padmaps.ready(REMOTE_MAP) == ""
    assert padmaps.complete(KODI_MAP.replace('vid="054C"', 'vid="045E"')) is None
    assert padmaps.complete(KODI_MAP.replace('provider="android"', 'provider="udev"')) is None
    assert padmaps.complete(KODI_MAP.replace('<feature name="x" button="2"/>', "")) is None
    assert padmaps.complete(KODI_MAP[:300]) is None and padmaps.complete("") is None


def aged(path, text, age):
    path.write_text(text, encoding="utf-8", newline="\n")
    when = time.time() - age
    os.utime(path, (when, when))
    return path


def test_the_folder_is_tended_where_kodi_made_it(tmp_path):
    assert padmaps.tend(str(tmp_path / "missing"), time.time()) == padmaps.Tended("", [])
    kodis = aged(tmp_path / "DualSense_Wireless_Controller_v054C_p0CE6_13b_8a.xml", KODI_MAP, 60)
    fresh = aged(tmp_path / "Wireless_Controller_v054C_p09CC_13b_8a.xml", KODI_MAP.replace("0CE6", "09CC"), 0)
    remote = aged(tmp_path / "virtual-remote_v18D1_p0100_13b.xml", REMOTE_MAP, 60)
    seen = {}
    tended = padmaps.tend(str(tmp_path), time.time(), seen, verified=False)
    assert tended == padmaps.Tended("DualSense", [kodis.name])
    assert "game.controller.snes" in kodis.read_text(encoding="utf-8")
    assert "game.controller.snes" not in fresh.read_text(encoding="utf-8")  # still being written, maybe
    assert remote.read_text(encoding="utf-8") == REMOTE_MAP
    assert padmaps.tend(str(tmp_path), time.time() + padmaps.SETTLE, seen, verified=False) == \
        padmaps.Tended("DualShock 4", [fresh.name])  # the map made ready last
    assert not [name for name in os.listdir(tmp_path) if not name.endswith(".xml")]


def test_kodyfins_whole_maps_go_only_where_none_is_or_its_own_was(tmp_path):
    users = aged(tmp_path / "DualSense_Wireless_Controller_v054C_p0CE6_13b_8a.xml", KODI_MAP, 60)
    ours = dict(padmaps.static_maps())
    old = "Wireless_Controller_v054C_p05C4_13b_8a.xml"
    aged(tmp_path / old, ours[old].replace('button="0"', 'button="1"', 1), 60)
    tended = padmaps.tend(str(tmp_path), time.time(), verified=True)
    assert users.name in tended.written  # completed, never replaced
    assert padmaps.read_map(users.read_text(encoding="utf-8")).controllers[padmaps.DEFAULT] == \
        padmaps.read_map(KODI_MAP).controllers[padmaps.DEFAULT]
    for name, text in ours.items():
        if name != users.name:
            assert (tmp_path / name).read_text(encoding="utf-8") == text and name in tended.written
    assert padmaps.tend(str(tmp_path), time.time(), verified=True).written == []


def test_axes_come_from_dumpsys_as_kodi_numbers_them():
    # a touchpad listed first gives Kodi its X and Y: the left stick's numbers, the touchpad's range
    assert padmaps.axes_from_dumpsys(DUMPSYS) == ("X", "Y", "HAT_Y", "HAT_X", "RTRIGGER", "RZ", "Z", "LTRIGGER")
    gamepad = "\n".join(line for line in DUMPSYS.splitlines() if "source=MOUSE" not in line)
    assert padmaps.axes_from_dumpsys(gamepad) == padmaps.AXES
    assert padmaps.axes_from_dumpsys(DUMPSYS, "Edge") == () and padmaps.axes_from_dumpsys("") == ()
