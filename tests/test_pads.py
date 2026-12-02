"""kodyfin.pads: the game pads in Linux's list of input devices (invented devices but the DualSense's
kernel name)."""

import os
import sys

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "addons", "script.module.kodyfin", "lib"))

from kodyfin import pads  # noqa: E402

DEVICES = """I: Bus=0005 Vendor=054c Product=0ce6 Version=8100
N: Name="Sony Interactive Entertainment DualSense Wireless Controller"
P: Phys=
H: Handlers=event7
B: PROP=0
B: EV=20000b
B: KEY=7fdb000000000000 0 0 0 0
B: ABS=3003f

I: Bus=0005 Vendor=054c Product=0ce6 Version=8100
N: Name="Sony Interactive Entertainment DualSense Wireless Controller Motion Sensors"
H: Handlers=event8
B: KEY=7fdb000000000000 0 0 0 0

I: Bus=0005 Vendor=054c Product=0ce6 Version=8100
N: Name="Sony Interactive Entertainment DualSense Wireless Controller Touchpad"
H: Handlers=event9
B: KEY=6420 0 0 0 0 0 0 0 0

I: Bus=0005 Vendor=0957 Product=0006 Version=0001
N: Name="Mando Remoto TV"
H: Handlers=event3
B: KEY=4000000000000 0 10000000000 0 1000000 0 1680 0 0 0 0 0 0 0 0 1e

I: Bus=0003 Vendor=2dc8 Product=3106 Version=0110
N: Name="Pad Retro 8"
H: Handlers=event10 js0
B: KEY=0
"""


def test_finds_the_pads_and_nothing_else():
    assert pads.pads(DEVICES) == ["DualSense Wireless Controller", "Pad Retro 8"]


def test_thirty_two_bit_words():
    # A 32-bit kernel prints the same buttons in twice as many words
    text = 'N: Name="Pad 32"\nH: Handlers=event2\nB: KEY=ffdb0000 0 0 0 0 0 0 0 0 0\n'
    assert pads.pads(text) == ["Pad 32"]


def test_unreadable(tmp_path):
    assert pads.read(str(tmp_path / "none")) == ([], False)
    path = tmp_path / "devices"
    path.write_text(DEVICES)
    assert pads.read(str(path)) == (["DualSense Wireless Controller", "Pad Retro 8"], True)
