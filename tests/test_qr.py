import hashlib
import io

import pytest
from PIL import Image

from kodyfin import qr

# Codes decoded with OpenCV's two QR detectors when the encoder was written (every level and mask,
# versions 1 to 18, a thousand codes): their modules' fingerprints, so a change shows here
DECODED = [
    ("http://192.168.1.50:8095/k7vqm3", "M", None, 29, "27b83ef91fb753e3"),
    ("HELLO WORLD", "Q", None, 21, "c8f8e388ba1abb60"),
    ("x" * 120, "M", None, 45, "41c119024543b539"),  # version 7: with its version info
    ("https://trakt.tv/activate", "L", 5, 25, "29b25b39484f622a"),
    ("ñandú", "H", None, 21, "01dca46a80d9e7a6"),  # UTF-8 bytes
]


def fingerprint(modules):
    flat = "".join("1" if cell else "0" for row in modules for cell in row)
    return hashlib.sha256(flat.encode()).hexdigest()[:16]


@pytest.mark.parametrize("text,level,mask,size,expected", DECODED)
def test_codes_that_phones_read_stay_the_same(text, level, mask, size, expected):
    modules = qr.matrix(text, level=level, mask=mask)
    assert len(modules) == size and all(len(row) == size for row in modules)
    assert fingerprint(modules) == expected


def finder_at(modules, x, y):
    for dy in range(7):
        for dx in range(7):
            ring = max(abs(dx - 3), abs(dy - 3))
            if modules[y + dy][x + dx] != (ring != 2):
                return False
    return True


def test_the_three_finder_patterns_and_the_timing_lines():
    modules = qr.matrix("http://192.168.1.50:8095/k7vqm3")
    size = len(modules)
    assert finder_at(modules, 0, 0) and finder_at(modules, size - 7, 0) and finder_at(modules, 0, size - 7)
    assert [modules[6][x] for x in range(8, size - 8)] == [x % 2 == 0 for x in range(8, size - 8)]
    assert [modules[y][6] for y in range(8, size - 8)] == [y % 2 == 0 for y in range(8, size - 8)]
    assert modules[size - 8][8]  # the dark module


def format_info(modules):
    """The format's 15 bits as read around the top left finder."""
    bits = [modules[i][8] for i in range(6)] + [modules[7][8], modules[8][8], modules[8][7]]
    bits += [modules[8][14 - i] for i in range(9, 15)]
    return sum(1 << i for i, bit in enumerate(bits) if bit) ^ 0x5412


@pytest.mark.parametrize("level", "LMQH")
@pytest.mark.parametrize("mask", range(8))
def test_the_format_says_the_level_and_the_mask(level, mask):
    value = format_info(qr.matrix("kodyfin", level=level, mask=mask))
    data = value >> 10
    assert data >> 3 == qr.LEVELS[level][1] and data & 7 == mask
    # its BCH remainder checks out
    rem = data
    for _ in range(10):
        rem = (rem << 1) ^ ((rem >> 9) * 0x537)
    assert value & 0x3FF == rem


def test_versions_grow_with_the_text():
    assert len(qr.matrix("a" * 14, level="M")) == 21  # version 1 holds 14 bytes at M
    assert len(qr.matrix("a" * 15, level="M")) == 25
    assert len(qr.matrix("a" * 300, level="L")) == 4 * 11 + 17  # version 11: a 16-bit length from 10
    with pytest.raises(ValueError):
        qr.matrix("a" * 3000, level="H")
    with pytest.raises(ValueError):
        qr.matrix("a", level="X")


def test_the_png_is_whole_pixels_with_its_quiet_zone():
    modules = qr.matrix("http://10.0.0.2:8095/abcdef")
    data = qr.png(modules, scale=8, border=4)
    image = Image.open(io.BytesIO(data)).convert("RGB")
    size = (len(modules) + 8) * 8
    assert image.size == (size, size)
    assert image.getpixel((0, 0)) == (255, 255, 255)
    assert image.getpixel((4 * 8 + 3, 4 * 8 + 3)) == (0x0A, 0x0B, 0x0E)  # the finder's corner
    for y in range(len(modules)):
        for x in range(len(modules)):
            expected = (0x0A, 0x0B, 0x0E) if modules[y][x] else (255, 255, 255)
            assert image.getpixel(((x + 4) * 8 + 7, (y + 4) * 8 + 7)) == expected


def test_the_png_fills_its_canvas_with_every_module_on_whole_pixels():
    # The wizard's image control is 296 px: a PNG of that size is drawn 1:1, the code centred
    modules = qr.matrix("http://192.168.1.50:8095/k7vqm3")
    scale = qr.fitting_scale(modules, 296)
    assert scale == 296 // (len(modules) + 8)
    image = Image.open(io.BytesIO(qr.png(modules, scale=scale, canvas=296))).convert("RGB")
    assert image.size == (296, 296)
    offset = (296 - (len(modules) + 8) * scale) // 2 + 4 * scale
    for y in range(len(modules)):
        for x in range(len(modules)):
            expected = (0x0A, 0x0B, 0x0E) if modules[y][x] else (255, 255, 255)
            for dx, dy in ((0, 0), (scale - 1, scale - 1)):
                assert image.getpixel((offset + x * scale + dx, offset + y * scale + dy)) == expected
    assert image.getpixel((0, 295)) == (255, 255, 255) and image.getpixel((295, 0)) == (255, 255, 255)
    # Never smaller than the code: a canvas too small leaves the PNG at the code's own size
    assert Image.open(io.BytesIO(qr.png(modules, scale=8, canvas=10))).size == ((len(modules) + 8) * 8,) * 2
