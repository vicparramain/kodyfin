"""QR codes for the phone: the setup wizard shows one that opens its page on the phone, where a
key or an account is typed (kodyfin.phoneform). Kodi draws no QR code, so the wizard writes it as
a PNG and shows it as an image.

A small encoder after ISO/IEC 18004, as Project Nayuki's reference library writes it (MIT): byte
mode only, versions 1 to 40, the error correction level asked for (M by default: a phone reads it
across the room), the mask with the lowest penalty. png() draws it with its quiet zone, a whole
number of pixels a module so Kodi draws it sharp at 1080p.

Pure: no Kodi.
"""

import struct
import zlib

# Error correction levels: their order in the tables below, and the two bits of the format info
LEVELS = {"L": (0, 1), "M": (1, 0), "Q": (2, 3), "H": (3, 2)}

# Per level, per version (index 0 unused): error correction codewords in each block, and blocks
ECC_PER_BLOCK = (
    (-1, 7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28, 28, 28, 30, 30, 26, 28, 30,
     30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
    (-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26, 26, 28, 28, 28, 28, 28, 28,
     28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28),
    (-1, 13, 22, 18, 26, 18, 24, 18, 22, 20, 24, 28, 26, 24, 20, 30, 24, 28, 28, 26, 30, 28, 30, 30, 30, 30, 28, 30,
     30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
    (-1, 17, 28, 22, 16, 22, 28, 26, 26, 24, 28, 24, 28, 22, 24, 24, 30, 28, 28, 26, 28, 30, 24, 30, 30, 30, 30, 30,
     30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
)
BLOCKS = (
    (-1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8, 8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17,
     18, 19, 19, 20, 21, 22, 24, 25),
    (-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16, 17, 17, 18, 20, 21, 23, 25, 26, 28, 29,
     31, 33, 35, 37, 38, 40, 43, 45, 47, 49),
    (-1, 1, 1, 2, 2, 4, 4, 6, 6, 8, 8, 8, 10, 12, 16, 12, 17, 16, 18, 21, 20, 23, 23, 25, 27, 29, 34, 34, 35, 38,
     40, 43, 45, 48, 51, 53, 56, 59, 62, 65, 68),
    (-1, 1, 1, 2, 4, 4, 4, 5, 6, 8, 8, 11, 11, 16, 16, 18, 16, 19, 21, 25, 25, 25, 34, 30, 32, 35, 37, 40, 42, 45,
     48, 51, 54, 57, 60, 63, 66, 70, 74, 77, 81),
)

# The penalty rules' weights
N1, N2, N3, N4 = 3, 3, 40, 10

MASKS = (
    lambda x, y: (x + y) % 2,
    lambda x, y: y % 2,
    lambda x, y: x % 3,
    lambda x, y: (x + y) % 3,
    lambda x, y: (x // 3 + y // 2) % 2,
    lambda x, y: x * y % 2 + x * y % 3,
    lambda x, y: (x * y % 2 + x * y % 3) % 2,
    lambda x, y: ((x + y) % 2 + x * y % 3) % 2,
)


def raw_modules(version):
    """Modules left for data and error correction once the function patterns are drawn."""
    result = (16 * version + 128) * version + 64
    if version >= 2:
        count = version // 7 + 2
        result -= (25 * count - 10) * count - 55
        if version >= 7:
            result -= 36
    return result


def data_codewords(version, level):
    order = LEVELS[level][0]
    return raw_modules(version) // 8 - ECC_PER_BLOCK[order][version] * BLOCKS[order][version]


def _multiply(x, y):
    """In GF(2^8) modulo x^8 + x^4 + x^3 + x^2 + 1."""
    z = 0
    for i in range(7, -1, -1):
        z = (z << 1) ^ ((z >> 7) * 0x11D)
        z ^= ((y >> i) & 1) * x
    return z


def _divisor(degree):
    result = [0] * (degree - 1) + [1]
    root = 1
    for _ in range(degree):
        for j in range(degree):
            result[j] = _multiply(result[j], root)
            if j + 1 < degree:
                result[j] ^= result[j + 1]
        root = _multiply(root, 0x02)
    return result


def _remainder(data, divisor):
    result = [0] * len(divisor)
    for byte in data:
        factor = byte ^ result.pop(0)
        result.append(0)
        for i, coefficient in enumerate(divisor):
            result[i] ^= _multiply(coefficient, factor)
    return result


def _codewords(data, version, level):
    """The data with its error correction, split into blocks and interleaved."""
    order = LEVELS[level][0]
    count, ecc = BLOCKS[order][version], ECC_PER_BLOCK[order][version]
    raw = raw_modules(version) // 8
    short_count, short_length = count - raw % count, raw // count
    divisor = _divisor(ecc)
    blocks, k = [], 0
    for i in range(count):
        part = list(data[k:k + short_length - ecc + (0 if i < short_count else 1)])
        k += len(part)
        check = _remainder(part, divisor)
        if i < short_count:
            part.append(0)  # room for the long blocks' extra byte, skipped below
        blocks.append(part + check)
    result = []
    for i in range(len(blocks[0])):
        for j, block in enumerate(blocks):
            if i != short_length - ecc or j >= short_count:
                result.append(block[i])
    return result


def _bits(text, version):
    """Byte mode: its indicator, the length, the bytes."""
    data = text.encode("utf-8") if isinstance(text, str) else bytes(text)
    length_bits = 8 if version <= 9 else 16
    bits = [0, 1, 0, 0]
    bits += [(len(data) >> i) & 1 for i in range(length_bits - 1, -1, -1)]
    for byte in data:
        bits += [(byte >> i) & 1 for i in range(7, -1, -1)]
    return bits, len(data)


def _pick_version(text, level):
    for version in range(1, 41):
        bits, length = _bits(text, version)
        if length < (256 if version <= 9 else 65536) and len(bits) <= data_codewords(version, level) * 8:
            return version, bits
    raise ValueError("too long for a QR code")


class _Grid:
    def __init__(self, version):
        self.version = version
        self.size = version * 4 + 17
        self.dark = [[False] * self.size for _ in range(self.size)]
        self.function = [[False] * self.size for _ in range(self.size)]

    def put(self, x, y, dark):
        self.dark[y][x] = dark
        self.function[y][x] = True

    def alignment_positions(self):
        if self.version == 1:
            return []
        count = self.version // 7 + 2
        step = (self.version * 8 + count * 3 + 5) // (count * 4 - 4) * 2
        return [6] + [self.size - 7 - i * step for i in range(count - 2, -1, -1)]

    def draw_function_patterns(self):
        for i in range(self.size):
            self.put(6, i, i % 2 == 0)
            self.put(i, 6, i % 2 == 0)
        for cx, cy in ((3, 3), (self.size - 4, 3), (3, self.size - 4)):
            for dy in range(-4, 5):
                for dx in range(-4, 5):
                    x, y = cx + dx, cy + dy
                    if 0 <= x < self.size and 0 <= y < self.size:
                        self.put(x, y, max(abs(dx), abs(dy)) not in (2, 4))
        positions = self.alignment_positions()
        last = len(positions) - 1
        for i, ax in enumerate(positions):
            for j, ay in enumerate(positions):
                if (i, j) in ((0, 0), (0, last), (last, 0)):
                    continue  # the finder patterns' corners
                for dy in range(-2, 3):
                    for dx in range(-2, 3):
                        self.put(ax + dx, ay + dy, max(abs(dx), abs(dy)) != 1)
        self.draw_format(0, "M")  # reserves its modules; the real ones go in with the mask
        self.draw_version()

    def draw_format(self, mask, level):
        data = LEVELS[level][1] << 3 | mask
        rem = data
        for _ in range(10):
            rem = (rem << 1) ^ ((rem >> 9) * 0x537)
        bits = (data << 10 | rem) ^ 0x5412
        bit = lambda i: (bits >> i) & 1 == 1  # noqa: E731
        for i in range(6):
            self.put(8, i, bit(i))
        self.put(8, 7, bit(6))
        self.put(8, 8, bit(7))
        self.put(7, 8, bit(8))
        for i in range(9, 15):
            self.put(14 - i, 8, bit(i))
        for i in range(8):
            self.put(self.size - 1 - i, 8, bit(i))
        for i in range(8, 15):
            self.put(8, self.size - 15 + i, bit(i))
        self.put(8, self.size - 8, True)  # always dark

    def draw_version(self):
        if self.version < 7:
            return
        rem = self.version
        for _ in range(12):
            rem = (rem << 1) ^ ((rem >> 11) * 0x1F25)
        bits = self.version << 12 | rem
        for i in range(18):
            dark = (bits >> i) & 1 == 1
            a, b = self.size - 11 + i % 3, i // 3
            self.put(a, b, dark)
            self.put(b, a, dark)

    def draw_codewords(self, codewords):
        i, total = 0, len(codewords) * 8
        right = self.size - 1
        while right >= 1:
            if right == 6:
                right = 5  # the vertical timing pattern
            for vert in range(self.size):
                for j in range(2):
                    x = right - j
                    upward = ((right + 1) & 2) == 0
                    y = self.size - 1 - vert if upward else vert
                    if not self.function[y][x] and i < total:
                        self.dark[y][x] = (codewords[i >> 3] >> (7 - (i & 7))) & 1 == 1
                        i += 1
            right -= 2

    def apply_mask(self, mask):
        test = MASKS[mask]
        for y in range(self.size):
            for x in range(self.size):
                if not self.function[y][x] and test(x, y) == 0:
                    self.dark[y][x] = not self.dark[y][x]

    def penalty(self):
        size, dark = self.size, self.dark
        result = 0

        def add_run(length, history):
            if history[0] == 0:
                length += size  # the light border before the first run
            history.insert(0, length)
            del history[7:]

        def finder_like(history):
            n = history[1]
            core = n > 0 and history[2] == history[4] == history[5] == n and history[3] == n * 3
            return ((1 if core and history[0] >= n * 4 and history[6] >= n else 0)
                    + (1 if core and history[6] >= n * 4 and history[0] >= n else 0))

        def finish(color, length, history):
            if color:
                add_run(length, history)
                length = 0
            add_run(length + size, history)  # the light border after the last run
            return finder_like(history)

        for lines in (dark, [list(column) for column in zip(*dark)]):
            for line in lines:
                color, run, history = False, 0, [0] * 7
                for cell in line:
                    if cell == color:
                        run += 1
                        if run == 5:
                            result += N1
                        elif run > 5:
                            result += 1
                    else:
                        add_run(run, history)
                        if not color:
                            result += finder_like(history) * N3
                        color, run = cell, 1
                result += finish(color, run, history) * N3
        for y in range(size - 1):
            for x in range(size - 1):
                if dark[y][x] == dark[y][x + 1] == dark[y + 1][x] == dark[y + 1][x + 1]:
                    result += N2
        count = sum(cell for row in dark for cell in row)
        total = size * size
        k = (abs(count * 20 - total * 10) + total - 1) // total - 1
        return result + k * N4


def matrix(text, level="M", mask=None):
    """The QR code of a text (UTF-8 bytes, in byte mode): rows of modules, True for dark, without
    the quiet zone. mask: 0 to 7, else the one with the lowest penalty."""
    if level not in LEVELS:
        raise ValueError("level is L, M, Q or H")
    version, bits = _pick_version(text, level)
    capacity = data_codewords(version, level) * 8
    bits += [0] * min(4, capacity - len(bits))  # the terminator
    bits += [0] * (-len(bits) % 8)
    data = [int("".join(map(str, bits[i:i + 8])), 2) for i in range(0, len(bits), 8)]
    pad = 0xEC
    while len(data) < capacity // 8:
        data.append(pad)
        pad ^= 0xEC ^ 0x11
    grid = _Grid(version)
    grid.draw_function_patterns()
    grid.draw_codewords(_codewords(data, version, level))
    if mask is None:
        best = None
        for candidate in range(8):
            grid.apply_mask(candidate)
            grid.draw_format(candidate, level)
            score = grid.penalty()
            if best is None or score < best[0]:
                best = (score, candidate)
            grid.apply_mask(candidate)  # undoes it: the mask is its own inverse
        mask = best[1]
    grid.apply_mask(mask)
    grid.draw_format(mask, level)
    return grid.dark


def fitting_scale(modules, canvas, border=4):
    """The largest whole number of pixels a module that fits the code and its quiet zone in a
    canvas of that many pixels (at least 1)."""
    return max(1, canvas // (len(modules) + 2 * border))


def png(modules, scale=8, border=4, dark=(0x0A, 0x0B, 0x0E), light=(0xFF, 0xFF, 0xFF), canvas=None):
    """A PNG of the modules: scale pixels a module and border modules of quiet zone round them,
    dark modules on light, as phones read them best. canvas: the PNG's side in pixels, the code
    centred on it with more light round it, so an image control of that size draws every module
    on whole pixels (Kodi would scale a smaller PNG up, and soften it)."""
    code = (len(modules) + 2 * border) * scale
    size = max(code, canvas or 0)
    before = (size - code) // 2
    after = size - code - before
    light_row = bytes(light) * size
    rows = [b"\x00" + light_row] * before
    for y in range(-border, len(modules) + border):
        if 0 <= y < len(modules):
            line = bytearray(bytes(light) * before)
            for x in range(-border, len(modules) + border):
                on = 0 <= x < len(modules) and modules[y][x]
                line += bytes(dark if on else light) * scale
            line += bytes(light) * after
            row = bytes(line)
        else:
            row = light_row
        rows += [b"\x00" + row] * scale  # filter type 0 for every row
    rows += [b"\x00" + light_row] * after

    def chunk(kind, payload):
        body = kind + payload
        return struct.pack(">I", len(payload)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    header = struct.pack(">IIBBBBB", size, size, 8, 2, 0, 0, 0)  # 8-bit RGB
    return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(b"".join(rows), 9))
            + chunk(b"IEND", b""))
