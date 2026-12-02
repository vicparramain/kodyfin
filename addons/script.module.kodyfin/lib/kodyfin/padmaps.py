"""Button maps for PlayStation pads on Android (docs/retro.md, The DualSense on Google TV): a DualSense, a
DualSense Edge or a DualShock 4 plays every console with nothing to set up. No Kodi imports.

How Kodi sees a pad on Android (Kodi 21.2 and 22, AndroidJoystickState.cpp): its buttons are the Android key
codes it has, numbered in KEYCODES' order; its axes are the Android axes it reports (AXIS_IDS), numbered in the
order Android lists them (dumpsys input's Motion Ranges), BRAKE and GAS taken as LTRIGGER and RTRIGGER. With no
map for a pad Kodi makes one itself (CAddonButtonMap::Load asks the bus, InitializeButtonMap): Android's standard
keys to the default controller's features, the HAT axes to the D-pad, the triggers' axes over their buttons (a
PlayStation pad's digital L2 and R2 then ignored, its look game.controller.ps.dualanalog), X and Y the left stick,
Z and RZ the right. peripheral.joystick saves it in the profile's buttonmaps/xml/android/ as
<name>_v<VID>_p<PID>_<N>b_<M>a.xml (its RootFileName: the name made safe for a URL and cut at 50 characters), and
gives each console's controller from that default one through what it learned from its own maps
(ControllerTransformer): positional for most consoles, oddly for the Virtual Boy, nothing for the PC Engine.

So Kodyfin completes a PlayStation pad's map with each console's controller (CONSOLES), positional as board 144
says (on a Super Nintendo, Cross is B, Circle A, Square Y, Triangle X), taken from the map's own default
controller: Kodi's numbering is never guessed. Only a map holding the default controller alone, as Kodi makes
it, is completed; one with a console of its own is the user's and stays as it is.

Kodyfin can also write a whole map before a pad is ever connected (static_maps), from Android 14's key layouts
for Sony's pads: where no map of that name is, and again only while it opens with MARK (peripheral.joystick
writes a map without it once its buttons are changed in Kodi's setup). Since Android 12 the axes come in an
order no rule fixes (JoystickInputMapper's unordered_map, and a pad's touchpad and sensors are sub-devices of
the same input device), so AXES holds what the TV lists (axes_from_dumpsys), and the service writes those maps
only once VERIFIED."""

import os
import re
import xml.etree.ElementTree as ET
from collections import namedtuple
from xml.sax.saxutils import escape

PROVIDER = "android"
DEFAULT = "game.controller.default"
PLAYSTATION = "game.controller.ps.dualanalog"  # Kodi's CONTROLLER_ID_PLAYSTATION (ControllerIDs.h, 21 and 22)
MARK = "Kodyfin's map"  # the comment Kodyfin's own maps open with
STEP = "    "  # tinyxml2's indent, as peripheral.joystick writes its maps
SETTLE = 3  # s a map must hold still before it is completed (peripheral.joystick may be writing it)

# Kodi's Android driver: the key codes it asks a pad for, in order (ButtonKeycodes), a pad's buttons numbered
# among those it has; the axes it takes (AxisIDs); and the default controller's feature each key stands for
# (AndroidJoystickTranslator::TranslateJoystickButton)
KEYCODES = ("BUTTON_A", "BUTTON_B", "BUTTON_C", "BUTTON_X", "BUTTON_Y", "BUTTON_Z", "BACK", "MENU", "HOME",
            "BUTTON_SELECT", "BUTTON_MODE", "BUTTON_START", "BUTTON_L1", "BUTTON_R1", "BUTTON_L2", "BUTTON_R2",
            "BUTTON_THUMBL", "BUTTON_THUMBR", "DPAD_UP", "DPAD_RIGHT", "DPAD_DOWN", "DPAD_LEFT",
            "DPAD_CENTER") + tuple("BUTTON_{}".format(n) for n in range(1, 17))
AXIS_IDS = ("HAT_X", "HAT_Y", "X", "Y", "Z", "RX", "RY", "RZ", "LTRIGGER", "RTRIGGER", "GAS", "BRAKE",
            "THROTTLE", "RUDDER", "WHEEL") + tuple("GENERIC_{}".format(n) for n in range(1, 17))
FOLD = {"BRAKE": "LTRIGGER", "GAS": "RTRIGGER"}  # Kodi's MapAxisIds: one axis for both
KEY_FEATURES = {
    "BUTTON_A": "a", "DPAD_CENTER": "a", "BUTTON_B": "b", "BUTTON_X": "x", "BUTTON_Y": "y",
    "BUTTON_START": "start", "MENU": "start", "BUTTON_SELECT": "back", "BACK": "back", "BUTTON_MODE": "guide",
    "HOME": "guide", "DPAD_UP": "up", "DPAD_RIGHT": "right", "DPAD_DOWN": "down", "DPAD_LEFT": "left",
    "BUTTON_L1": "leftbumper", "BUTTON_R1": "rightbumper", "BUTTON_L2": "lefttrigger",
    "BUTTON_R2": "righttrigger", "BUTTON_THUMBL": "leftthumb", "BUTTON_THUMBR": "rightthumb"}

# What Android 14 makes of a Sony pad on the kernel's hid-playstation or hid-sony: AOSP's
# Vendor_054c_Product_0ce6.kl (DualSense), 0df2 (Edge) and 05c4 and 09cc's _Version_8000, 8100 and 8111
# (DualShock 4) give these keys; a kernel with neither driver takes 0ce6_fallback.kl, which adds BUTTON_1
# (the touchpad's click), a 14th button
BUTTONS = ("BUTTON_A", "BUTTON_B", "BUTTON_X", "BUTTON_Y", "BUTTON_L1", "BUTTON_R1", "BUTTON_L2", "BUTTON_R2",
           "BUTTON_THUMBL", "BUTTON_THUMBR", "BUTTON_SELECT", "BUTTON_START", "BUTTON_MODE")
# ... and its axes in the order dumpsys input lists the pad's Motion Ranges (axes_from_dumpsys): Android 14's
# libc++ walks the evdev axes it holds (ABS_X 0 to ABS_HAT0Y 17) from the last in, for the gamepad alone. The one
# line to change once the TV shows the pad, with VERIFIED.
AXES = ("HAT_Y", "HAT_X", "RTRIGGER", "RZ", "Z", "LTRIGGER", "Y", "X")
VERIFIED = False  # AXES checked on the TV: until then the service writes no whole map and Kodi makes its own

Pad = namedtuple("Pad", "label vid pid names")
# Each pad's names: over Bluetooth, then over USB (the kernel's HID name: its maker's strings)
PADS = (
    Pad("DualSense", 0x054C, 0x0CE6, ("DualSense Wireless Controller",
                                       "Sony Interactive Entertainment DualSense Wireless Controller")),
    Pad("DualSense Edge", 0x054C, 0x0DF2, ("DualSense Edge Wireless Controller",
                                            "Sony Interactive Entertainment DualSense Edge Wireless Controller")),
    Pad("DualShock 4", 0x054C, 0x09CC, ("Wireless Controller", "Sony Interactive Entertainment Wireless Controller")),
    Pad("DualShock 4", 0x054C, 0x05C4, ("Wireless Controller", "Sony Computer Entertainment Wireless Controller")),
)
BY_ID = {(pad.vid, pad.pid): pad for pad in PADS}

# Each console's controller from the default one, by position (board 144), for the controllers Juegos' cores
# take (their topology.xml): a console's feature, the default feature it takes; "stick.direction" for one way of
# a stick, a stick's name for the whole stick.
DPAD = {"up": "up", "right": "right", "down": "down", "left": "left"}
RIGHT_STICK = ("rightstick.up", "rightstick.right", "rightstick.down", "rightstick.left")
PS = dict(DPAD, cross="a", circle="b", square="x", triangle="y", start="start", select="back",
          leftbumper="leftbumper", rightbumper="rightbumper", lefttrigger="lefttrigger", righttrigger="righttrigger")
PS_ANALOG = dict(PS, analog="guide", l3="leftthumb", r3="rightthumb", leftstick="leftstick",
                 rightstick="rightstick")
CONSOLES = {
    "game.controller.nes": dict(DPAD, b="a", a="b", start="start", select="back"),
    "game.controller.snes": dict(DPAD, b="a", a="b", y="x", x="y", start="start", select="back",
                                 leftbumper="leftbumper", rightbumper="rightbumper"),
    "game.controller.n64": dict(DPAD, a="a", b="x", z="lefttrigger", start="start", leftbumper="leftbumper",
                                rightbumper="rightbumper", analogstick="leftstick",
                                **dict(zip(("cup", "cright", "cdown", "cleft"), RIGHT_STICK))),
    "game.controller.gameboy": dict(DPAD, b="a", a="b", start="start", select="back"),
    "game.controller.gba": dict(DPAD, b="a", a="b", start="start", select="back", leftbumper="leftbumper",
                                rightbumper="rightbumper"),
    "game.controller.genesis.3button": dict(DPAD, a="x", b="a", c="b", start="start", mode="back"),
    "game.controller.genesis.6button": dict(DPAD, a="x", b="a", c="b", x="leftbumper", y="y", z="rightbumper",
                                            start="start", mode="back"),
    "game.controller.ps.gamepad": PS,
    "game.controller.ps.dualanalog": PS_ANALOG,
    "game.controller.ps.dualshock": PS_ANALOG,
    "game.controller.pce": dict(DPAD, ii="a", i="b", iii="x", iv="y", v="leftbumper", vi="rightbumper",
                                select="back", run="start"),
    "game.controller.ngp": dict(DPAD, a="a", b="b", option="start"),
    "game.controller.ws": dict(dict(zip(("yup", "yright", "ydown", "yleft"), RIGHT_STICK)), a="b", b="a",
                               start="start", xup="up", xright="right", xdown="down", xleft="left"),
    "game.controller.vb": dict(dict(zip(("rightup", "rightright", "rightdown", "rightleft"), RIGHT_STICK)),
                               a="b", b="a", start="start", select="back", leftbumper="leftbumper",
                               rightbumper="rightbumper", leftup="up", leftright="right", leftdown="down",
                               leftleft="left"),
    "game.controller.atari.lynx": dict(DPAD, b="a", a="b", pause="start", option1="leftbumper",
                                       option2="rightbumper"),
    "game.controller.atari.2600": dict(DPAD, fire="a", select="back", reset="start"),
}
PAD_FEATURES = ("a", "b", "x", "y", "up", "right", "down", "left")  # a default controller that is a pad's
DIRECTIONS = ("up", "down", "right", "left")  # peripheral.joystick's order in a stick

Map = namedtuple("Map", "name provider vid pid controllers")
Tended = namedtuple("Tended", "ready written")


# ----- names ---------------------------------------------------------------------------------------------------

def safe_name(name):
    """kodi::tools::StringUtils::MakeSafeUrl: each byte of the name that is no letter, digit or -._~ as _."""
    return "".join(chr(byte) if chr(byte).isascii() and (chr(byte).isalnum() or chr(byte) in "-._~") else "_"
                   for byte in name.encode("utf-8"))


def file_name(name, vid, pid, buttons, axes, hats=0):
    """peripheral.joystick's file for a device (CStorageUtils::RootFileName), .xml."""
    parts = [safe_name(name)[:50], "v{:04X}".format(vid), "p{:04X}".format(pid)]
    parts += ["{}{}".format(count, unit) for count, unit in ((buttons, "b"), (hats, "h"), (axes, "a")) if count]
    return "_".join(parts) + ".xml"


# ----- the default controller, as Kodi maps it ------------------------------------------------------------------

def kodi_axes(axes):
    """Kodi's axes, from the axes Android lists in order: each once, BRAKE and GAS folded, the rest dropped."""
    found = []
    for axis in axes:
        axis = FOLD.get(axis, axis)
        if axis in AXIS_IDS and axis not in found:
            found.append(axis)
    return found


def kodi_default(buttons=BUTTONS, axes=AXES):
    """(features, ignored buttons, look) of the default controller as Kodi's Android driver maps a pad with
    these keys and axes itself (CAndroidJoystickState::InitializeButtonMap). A feature is a primitive, (attribute,
    value) as the map writes it, or a stick's {direction: primitive}."""
    present = [code for code in KEYCODES if code in buttons]
    numbered = kodi_axes(axes)
    features = {}
    for index, code in enumerate(present):
        feature = KEY_FEATURES.get(code)
        if feature and feature not in features:
            features[feature] = ("button", str(index))

    def half(axis, sign):
        return ("axis", "{}{}".format(sign, numbered.index(axis)))

    have = set(numbered)
    if "HAT_X" in have:
        features["left"], features["right"] = half("HAT_X", "-"), half("HAT_X", "+")
    if "HAT_Y" in have:
        features["up"], features["down"] = half("HAT_Y", "-"), half("HAT_Y", "+")
    for axis, feature in (("LTRIGGER", "lefttrigger"), ("RTRIGGER", "righttrigger")):
        if axis in have:
            features[feature] = half(axis, "+")
    for across, down, feature in (("X", "Y", "leftstick"), ("Z", "RZ", "rightstick")):
        if across in have and down in have:
            features[feature] = {"up": half(down, "-"), "down": half(down, "+"), "right": half(across, "+"),
                                 "left": half(across, "-")}
    ignored, look = [], ""
    if {"BUTTON_L2", "BUTTON_R2"} <= set(present) and {"LTRIGGER", "RTRIGGER"} <= have:
        look = PLAYSTATION
        ignored = [present.index("BUTTON_L2"), present.index("BUTTON_R2")]
    return features, ignored, look


# ----- each console's controller ----------------------------------------------------------------------------------

def consoles_from(default):
    """{controller: features} of each console in CONSOLES, from a map's default controller; a console's feature
    whose source the map lacks is left out (Kodi leaves it unmapped)."""
    consoles = {}
    for controller, table in CONSOLES.items():
        features = {}
        for name, source in table.items():
            stick, _, direction = source.partition(".")
            value = default.get(stick)
            if direction:
                value = value.get(direction) if isinstance(value, dict) else None
            elif isinstance(value, dict) != (name in ("analogstick", "leftstick", "rightstick")):
                value = None  # a stick only for a stick
            if value:
                features[name] = value
        if features:
            consoles[controller] = features
    return consoles


# ----- the XML peripheral.joystick reads ---------------------------------------------------------------------

def controller_lines(controller, features, indent):
    lines = ['{}<controller id="{}">'.format(indent, controller)]
    inner = indent + STEP
    for name in sorted(features):
        value = features[name]
        if isinstance(value, dict):
            lines.append('{}<feature name="{}">'.format(inner, name))
            lines += ['{}{}<{} {}="{}"/>'.format(inner, STEP, way, *value[way]) for way in DIRECTIONS if way in value]
            lines.append("{}</feature>".format(inner))
        else:
            lines.append('{}<feature name="{}" {}="{}"/>'.format(inner, name, *value))
    lines.append("{}</controller>".format(indent))
    return lines


def map_text(pad, name, buttons=BUTTONS, axes=AXES):
    """A whole map of the pad under this name, Kodyfin's: its default controller as Kodi would map it, and
    each console's."""
    features, ignored, look = kodi_default(buttons, axes)
    device = STEP
    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             "<!-- {} for the {} (kodyfin.padmaps): Kodyfin may write it again while this line is here; "
             "Kodi leaves the line out once the pad's buttons are changed in its setup. -->".format(MARK, pad.label),
             "<buttonmap>",
             '{}<device name="{}" provider="{}" vid="{:04X}" pid="{:04X}" buttoncount="{}" axiscount="{}">'.format(
                 device, escape(name, {'"': "&quot;"}), PROVIDER, pad.vid, pad.pid, len(buttons),
                 len(kodi_axes(axes))),
             "{}<configuration>".format(device + STEP)]
    if look:
        lines.append('{}<appearance id="{}"/>'.format(device + STEP * 2, look))
    lines += ['{}<button index="{}" ignore="true"/>'.format(device + STEP * 2, index) for index in ignored]
    lines.append("{}</configuration>".format(device + STEP))
    lines += controller_lines(DEFAULT, features, device + STEP)
    consoles = consoles_from(features)
    for controller in sorted(consoles):
        lines += controller_lines(controller, consoles[controller], device + STEP)
    lines += ["{}</device>".format(device), "</buttonmap>", ""]
    return "\n".join(lines)


def static_maps(buttons=BUTTONS, axes=AXES):
    """[(file name, text)] of Kodyfin's whole maps: each pad under each of its names."""
    count = len(kodi_axes(axes))
    return [(file_name(name, pad.vid, pad.pid, len(buttons), count), map_text(pad, name, buttons, axes))
            for pad in PADS for name in pad.names]


def read_map(text):
    """Map of a map's text, or None when it is no button map."""
    try:
        root = ET.fromstring(text.encode("utf-8"))
    except ET.ParseError:
        return None
    device = root.find("device")
    if root.tag != "buttonmap" or device is None:
        return None
    controllers = {}
    for controller in device.findall("controller"):
        features = {}
        for feature in controller.findall("feature"):
            primitive = [(key, value) for key, value in feature.attrib.items() if key != "name"]
            if primitive:
                features[feature.get("name")] = primitive[0]
            else:
                features[feature.get("name")] = {way.tag: next(iter(way.attrib.items()))
                                                 for way in feature if way.attrib}
        controllers[controller.get("id")] = features

    def number(key):
        try:
            return int(device.get(key, ""), 16)
        except ValueError:
            return -1
    return Map(device.get("name", ""), device.get("provider", ""), number("vid"), number("pid"), controllers)


def pad_of(found):
    """The PlayStation pad an Android map is for, or None."""
    if found is None or found.provider != PROVIDER:
        return None
    return BY_ID.get((found.vid, found.pid))


def complete(text):
    """The map's text with each console's controller added from its own default controller, Kodi's lines
    untouched; None when there is nothing to add: no PlayStation pad's map on Android, a map holding more than
    the default controller (the user's), or a default controller without a pad's face buttons and D-pad."""
    found = read_map(text)
    if pad_of(found) is None or set(found.controllers) != {DEFAULT}:
        return None
    default = found.controllers[DEFAULT]
    if not all(feature in default for feature in PAD_FEATURES):
        return None
    consoles = consoles_from(default)
    end = text.rfind("</device>")
    if not consoles or end < 0:
        return None
    start = text.rfind("\n", 0, end) + 1
    indent = text[start:end]
    if indent.strip():  # </device> after other text on its line
        start, indent = end, ""
    block = "".join(line + "\n" for controller in sorted(consoles)
                    for line in controller_lines(controller, consoles[controller], indent + STEP))
    return text[:start] + block + text[start:]


def ready(text):
    """The label of the PlayStation pad this map makes ready (its default controller and a console's), or ""."""
    found = read_map(text)
    pad = pad_of(found)
    if pad is None or DEFAULT not in found.controllers or len(found.controllers) < 2:
        return ""
    return pad.label if all(feature in found.controllers[DEFAULT] for feature in PAD_FEATURES) else ""


# ----- the profile's folder (service.kodyfin) ---------------------------------------------------------------

def read_text(path):
    try:
        with open(path, encoding="utf-8") as handle:
            return handle.read()
    except (OSError, UnicodeDecodeError):
        return None


def write_text(path, text):
    """Whole or not at all: peripheral.joystick may read the folder meanwhile (it lists only .xml)."""
    part = path + ".kodyfin-part"
    try:
        with open(part, "w", encoding="utf-8", newline="\n") as handle:
            handle.write(text)
        os.replace(part, path)
        return True
    except OSError:
        try:
            os.remove(part)
        except OSError:
            pass
        return False


def tend(folder, now, seen=None, verified=None):
    """Kodyfin's whole maps where no map of that name is (once VERIFIED), Kodi's own maps of a PlayStation pad
    completed with each console; Tended(the label of the pad whose map was made ready last, or "", [files
    written]). Only in a folder that exists: peripheral.joystick's for Android, which Kodi makes. seen keeps
    each map's (time, label) between calls, so an unchanged map is not read again."""
    seen = {} if seen is None else seen
    if not os.path.isdir(folder):
        return Tended("", [])
    written = []
    if VERIFIED if verified is None else verified:
        for name, text in static_maps():
            path = os.path.join(folder, name)
            if os.path.exists(path):
                current = read_text(path)
                if current is None or current == text or MARK not in current[:200]:
                    continue  # Kodi's or the user's map, or Kodyfin's as it is
            if write_text(path, text):
                written.append(name)
    try:
        names = sorted(name for name in os.listdir(folder) if name.endswith(".xml"))
    except OSError:
        return Tended("", written)
    labels = []
    for name in names:
        path = os.path.join(folder, name)
        try:
            changed = os.path.getmtime(path)
        except OSError:
            continue
        known = seen.get(name)
        if known is None or known[0] != changed:
            if now - changed < SETTLE:
                continue  # peripheral.joystick may still be writing it: next time
            text = read_text(path)
            if text is None:
                continue
            fuller = complete(text)
            if fuller is not None and write_text(path, fuller):
                written.append(name)
                text = fuller
                try:
                    changed = os.path.getmtime(path)
                except OSError:
                    continue
            known = seen[name] = (changed, ready(text))
        if known[1]:
            labels.append(known)
    labels.sort()
    return Tended(labels[-1][1] if labels else "", written)


def axes_from_dumpsys(text, name="DualSense"):
    """AXES from `adb shell dumpsys input`: the Motion Ranges of the input reader's device whose name holds
    name, in order, as Kodi numbers them (each axis once, the first listed, BRAKE and GAS folded)."""
    lines = text.splitlines()
    for at, line in enumerate(lines):
        head = re.match(r"(\s*)Device -?\d+: (.*)$", line)
        if not head or name.lower() not in head.group(2).lower():
            continue
        depth, axes = len(head.group(1)), []
        for after in lines[at + 1:]:
            if after.strip() and len(after) - len(after.lstrip()) <= depth:
                break
            motion = re.match(r"\s*([A-Z][A-Z0-9_]*): source=", after)
            if motion:
                axes.append(motion.group(1))
        if axes:
            return tuple(kodi_axes(axes))
    return ()
