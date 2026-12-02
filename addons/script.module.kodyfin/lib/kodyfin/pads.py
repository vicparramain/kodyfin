"""The game pads connected (docs/retro.md, The DualSense on Google TV): Kodi tells a skin, JSON-RPC and
Python nothing of them (no infolabel, no JSON-RPC method, no Python call in Kodi 21 or 22; only its own
Peripherals screen lists them), so the service reads Linux's list of input devices, /proc/bus/input/devices,
lock-free, where the system lets an app read it (to check on the TV: Android's SELinux may refuse).

A pad is a device with a gamepad's four face buttons (the kernel's BTN_SOUTH, EAST, NORTH and WEST,
0x130, 0x131, 0x133 and 0x134) or a joystick handler (js), never the remote, a keyboard or a pad's own motion sensors or touchpad.
No Kodi imports."""

import re

DEVICES = "/proc/bus/input/devices"
FACE = (0x130, 0x131, 0x133, 0x134)  # BTN_SOUTH, BTN_EAST, BTN_NORTH, BTN_WEST
NOT_PADS = re.compile(r"motion sensors|touchpad|accelerometer|gyro|consumer control|keyboard|mouse", re.I)
# Kernel names made plainer for the household (the DualSense's kernel name, its maker first)
PLAIN = ((re.compile(r"^sony interactive entertainment\s+", re.I), ""), (re.compile(r"^microsoft\s+x-box", re.I), "Xbox"))


def _bits(words, word_bits):
    """The set bits of a bitmap /proc prints as hex words, most significant first."""
    found = set()
    for position, word in enumerate(reversed(words)):
        try:
            value = int(word, 16)
        except ValueError:
            return set()
        bit = 0
        while value:
            if value & 1:
                found.add(position * word_bits + bit)
            value >>= 1
            bit += 1
    return found


def has_pad_buttons(key_words):
    """Whether a device's KEY bitmap holds a gamepad's four face buttons, read with the kernel's 64-bit or
    32-bit words (/proc prints a long each, and the Streamer's kernel may be either)."""
    for word_bits in (64, 32):
        bits = _bits(key_words, word_bits)
        if all(button in bits for button in FACE):
            return True
    return False


def plain_name(name):
    for pattern, replacement in PLAIN:
        name = pattern.sub(replacement, name)
    return name.strip()


def pads(text):
    """The names of the game pads in /proc/bus/input/devices' text, once each, in order."""
    found = []
    for block in re.split(r"\n\s*\n", text or ""):
        name, handlers, keys = "", "", []
        for line in block.splitlines():
            if line.startswith("N: Name="):
                name = line[len("N: Name="):].strip().strip('"')
            elif line.startswith("H: Handlers="):
                handlers = line[len("H: Handlers="):]
            elif line.startswith("B: KEY="):
                keys = line[len("B: KEY="):].split()
        if not name or NOT_PADS.search(name):
            continue
        if re.search(r"\bjs\d+\b", handlers) or has_pad_buttons(keys):
            plain = plain_name(name)
            if plain and plain not in found:
                found.append(plain)
    return found


def read(path=DEVICES):
    """(the pads' names, whether the list could be read at all)."""
    try:
        with open(path, encoding="utf-8", errors="replace") as handle:
            return pads(handle.read()), True
    except OSError:
        return [], False
