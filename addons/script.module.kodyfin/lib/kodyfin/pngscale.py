"""PNG pictures read, resized and written with zlib alone (docs/retro.md, Pictures): the service keeps
libretro's thumbnails at the size Juegos draws them, on a device whose Python has no PIL.

Reading takes every PNG libretro's thumbnails use: grey, RGB, palette, grey with alpha and RGBA, at 1 to
16 bits, interlaced or not; what comes out is 8-bit RGB, or RGBA when the picture has transparency.
Smaller: each new pixel the mean of the pixels it covers (alpha weighted). Bigger, for pixel art: each
pixel repeated a whole number of times, so Kodi's own scaling keeps the pixels crisp.

The work goes a band of rows at a time: between bands, between(rows) may sleep (the service's pause
before every CPU step) or return True to stop (Stopped). The slow parts are PNG's Average and Paeth
filters, a pixel at a time in Python; the rest is done by zlib, bytes and big integers. No Kodi
imports."""

import struct
import zlib
from itertools import accumulate
from operator import add, floordiv, mul

SIGNATURE = b"\x89PNG\r\n\x1a\n"
BAND = 24  # rows between two calls of between()
LEVEL = 6  # zlib's level for what is written
MAX_PIXELS = 25000000  # a picture larger than this is refused, not read (5000 x 5000)
# Adam7's passes: (first column, first row, column step, row step)
ADAM7 = ((0, 0, 8, 8), (4, 0, 8, 8), (0, 4, 4, 8), (2, 0, 4, 4), (0, 2, 2, 4), (1, 0, 2, 2), (0, 1, 1, 2))


class PngError(ValueError):
    """Not a PNG this reads (or a broken one)."""


class Stopped(Exception):
    """between() asked to stop."""


# ----- reading ---------------------------------------------------------------------------------------

def chunks(data):
    """[(type, body)] of a PNG's chunks, in order."""
    if data[:8] != SIGNATURE:
        raise PngError("not a PNG")
    found, at = [], 8
    while at + 8 <= len(data):
        length, kind = struct.unpack(">I4s", data[at:at + 8])
        body = data[at + 8:at + 8 + length]
        if len(body) != length:
            raise PngError("cut short")
        found.append((kind, body))
        at += 12 + length
        if kind == b"IEND":
            break
    return found


def size(data):
    """(width, height) from a PNG's header, or None when it is no PNG."""
    if data[:8] != SIGNATURE or data[12:16] != b"IHDR":
        return None
    return struct.unpack(">II", data[16:24])


_MASKS = {}


def _masks(n):
    """Big integers of n bytes: every other byte set, from the last (low), and the others (high)."""
    if n not in _MASKS:
        low = int.from_bytes(b"\xff\x00" * (n // 2 + 1), "big") & ((1 << (8 * n)) - 1)
        # b"\xff\x00..." read big-endian leaves the last byte 0 for an even count: shift to set it
        low = int.from_bytes((b"\x00\xff" * (n // 2 + 1))[-n:], "big") if n else 0
        _MASKS[n] = (low, (low << 8) & ((1 << (8 * n)) - 1))
    return _MASKS[n]


def _sub(line, bpp):
    out = bytearray(len(line))
    for channel in range(bpp):
        out[channel::bpp] = bytes(map((255).__and__, accumulate(line[channel::bpp])))
    return bytes(out)


def _up(line, prior):
    """Each byte plus the one above it, 256 wrapping: two sums of big integers, every other byte apart,
    so no carry reaches the next byte."""
    n = len(line)
    if not n:
        return line
    low, high = _masks(n)
    a, b = int.from_bytes(line, "big"), int.from_bytes(prior, "big")
    total = (((a & low) + (b & low)) & low) | (((a & high) + (b & high)) & high)
    return total.to_bytes(n, "big")


def _average(line, prior, bpp):
    out = bytearray(line)
    for i in range(min(bpp, len(out))):
        out[i] = (out[i] + (prior[i] >> 1)) & 255
    for i in range(bpp, len(out)):
        out[i] = (out[i] + ((out[i - bpp] + prior[i]) >> 1)) & 255
    return bytes(out)


def _paeth(line, prior, bpp):
    out = bytearray(line)
    for i in range(min(bpp, len(out))):
        out[i] = (out[i] + prior[i]) & 255
    for i in range(bpp, len(out)):
        a, b, c = out[i - bpp], prior[i], prior[i - bpp]
        pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - c - c)
        if pa <= pb and pa <= pc:
            out[i] = (out[i] + a) & 255
        elif pb <= pc:
            out[i] = (out[i] + b) & 255
        else:
            out[i] = (out[i] + c) & 255
    return bytes(out)


def _unfilter(kind, line, prior, bpp):
    if kind == 0:
        return line
    if kind == 1:
        return _sub(line, bpp)
    if kind == 2:
        return _up(line, prior)
    if kind == 3:
        return _average(line, prior, bpp)
    if kind == 4:
        return _paeth(line, prior, bpp)
    raise PngError("unknown filter {}".format(kind))


_BITS = {}


def _unpack_table(depth):
    """byte -> its 8 // depth samples, each in a byte, scaled to 0-255 for grey (scale) or kept (index)."""
    if depth not in _BITS:
        per = 8 // depth
        top = (1 << depth) - 1
        raw = [bytes(((value >> (8 - depth * (k + 1))) & top) for k in range(per)) for value in range(256)]
        _BITS[depth] = raw
    return _BITS[depth]


class Header(object):
    def __init__(self, body):
        if len(body) < 13:
            raise PngError("short header")
        (self.width, self.height, self.depth, self.colour, compression, filtering,
         self.interlace) = struct.unpack(">IIBBBBB", body[:13])
        if compression or filtering or self.interlace not in (0, 1):
            raise PngError("unknown method")
        samples = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}.get(self.colour)
        if not samples or self.depth not in (1, 2, 4, 8, 16) or (self.colour in (2, 4, 6) and self.depth < 8) \
                or (self.colour == 3 and self.depth == 16):
            raise PngError("unknown colour type {} at {} bits".format(self.colour, self.depth))
        if not self.width or not self.height or self.width * self.height > MAX_PIXELS:
            raise PngError("size {}x{}".format(self.width, self.height))
        self.samples = samples
        self.bpp = max(1, samples * self.depth // 8)  # filter's byte distance

    def stride(self, width):
        return (width * self.samples * self.depth + 7) // 8


class Picture(object):
    """A PNG's pixels as 8-bit RGB or RGBA rows (channels 3 or 4), read on demand by rows()."""

    def __init__(self, data):
        header, palette, trns, idat = None, None, None, []
        for kind, body in chunks(data):
            if kind == b"IHDR":
                header = Header(body)
            elif kind == b"PLTE":
                palette = body
            elif kind == b"tRNS":
                trns = body
            elif kind == b"IDAT":
                idat.append(body)
        if header is None or not idat:
            raise PngError("no header or no data")
        if header.colour == 3 and not palette:
            raise PngError("no palette")
        self.header, self.compressed = header, b"".join(idat)
        self.width, self.height = header.width, header.height
        self.tables = None
        if header.colour == 3:
            count = len(palette) // 3
            alpha = (trns or b"")[:count]
            reds = bytes(palette[i * 3] for i in range(count)).ljust(256, b"\x00")
            greens = bytes(palette[i * 3 + 1] for i in range(count)).ljust(256, b"\x00")
            blues = bytes(palette[i * 3 + 2] for i in range(count)).ljust(256, b"\x00")
            alphas = (alpha + b"\xff" * (count - len(alpha))).ljust(256, b"\xff")
            self.tables = (reds, greens, blues, alphas if alpha and min(alpha) < 255 else None)
        self.alpha = header.colour in (4, 6) or (self.tables is not None and self.tables[3] is not None)
        self.channels = 4 if self.alpha else 3

    def _raw_rows(self, between=None):
        """The unfiltered rows of the whole picture, in order, as (y, bytes); Adam7's passes put back
        together first (a list of the whole picture: interlaced thumbnails are small)."""
        header = self.header
        stream = zlib.decompressobj()
        pending = bytearray()
        source = memoryview(self.compressed)
        at = [0]

        def take(count):
            while len(pending) < count:
                if at[0] >= len(source):
                    tail = stream.flush()
                    if not tail:
                        raise PngError("data cut short")
                    pending.extend(tail)
                    continue
                pending.extend(stream.decompress(source[at[0]:at[0] + 65536]))
                at[0] += 65536
            out = bytes(pending[:count])
            del pending[:count]
            return out

        if not header.interlace:
            stride = header.stride(self.width)
            prior = bytes(stride)
            for y in range(self.height):
                line = take(stride + 1)
                prior = _unfilter(line[0], line[1:], prior, header.bpp)
                yield y, prior
                if between and y % BAND == BAND - 1 and between(y + 1):
                    raise Stopped()
            return
        # Adam7: each pass a small picture of its own; pixels go back to their places once all are read
        whole = [None] * self.height
        unpacked_width = self.width * header.samples * (2 if header.depth == 16 else 1)
        done = 0
        for x0, y0, dx, dy in ADAM7:
            width = (self.width - x0 + dx - 1) // dx if self.width > x0 else 0
            height = (self.height - y0 + dy - 1) // dy if self.height > y0 else 0
            if not width or not height:
                continue
            stride = header.stride(width)
            prior = bytes(stride)
            for row in range(height):
                line = take(stride + 1)
                prior = _unfilter(line[0], line[1:], prior, header.bpp)
                samples = self._samples(prior, width)
                y = y0 + row * dy
                if whole[y] is None:
                    whole[y] = bytearray(unpacked_width)
                step = header.samples * (2 if header.depth == 16 else 1)
                for k in range(step):
                    whole[y][x0 * step + k::dx * step] = samples[k::step]
                done += 1
                if between and done % BAND == 0 and between(done):
                    raise Stopped()
        for y, line in enumerate(whole):
            yield y, ("packed", bytes(line))

    def _samples(self, line, width):
        """A row's samples one byte each (16-bit ones keep both bytes; under 8 bits unpacked)."""
        header = self.header
        if header.depth >= 8:
            return line
        table = _unpack_table(header.depth)
        out = b"".join(map(table.__getitem__, line))[:width * header.samples]
        if header.colour == 0:  # grey under 8 bits: scaled to 0-255
            scale = 255 // ((1 << header.depth) - 1)
            out = bytes(value * scale for value in out)
        return out

    def _pixels(self, samples):
        """A row of samples (one byte each, or two at 16 bits) as RGB or RGBA bytes."""
        header = self.header
        if header.depth == 16:
            samples = samples[0::2]
        width = self.width
        if header.colour == 3:
            reds, greens, blues, alphas = self.tables
            out = bytearray(width * self.channels)
            out[0::self.channels] = samples.translate(reds)
            out[1::self.channels] = samples.translate(greens)
            out[2::self.channels] = samples.translate(blues)
            if alphas is not None:
                out[3::4] = samples.translate(alphas)
            return bytes(out)
        if header.colour == 0:
            out = bytearray(width * 3)
            out[0::3] = out[1::3] = out[2::3] = samples
            return bytes(out)
        if header.colour == 4:
            out = bytearray(width * 4)
            grey = samples[0::2]
            out[0::4] = out[1::4] = out[2::4] = grey
            out[3::4] = samples[1::2]
            return bytes(out)
        return bytes(samples)  # RGB, RGBA

    def rows(self, between=None):
        """The picture's rows, top to bottom, as RGB or RGBA bytes (channels)."""
        for _, line in self._raw_rows(between):
            if isinstance(line, tuple):  # Adam7's, put back together already unpacked
                yield self._pixels(line[1])
            else:
                yield self._pixels(self._samples(line, self.width))


# ----- writing -----------------------------------------------------------------------------------------

def _chunk(kind, body):
    return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body) & 0xFFFFFFFF)


def write(width, height, channels, rows, repeat=1):
    """A PNG of RGB (channels 3) or RGBA rows; each row repeat times (the copies filtered Up: nothing
    but zeros, which zlib packs to almost nothing)."""
    packer = zlib.compressobj(LEVEL)
    parts = []
    zeros = b"\x02" + bytes(width * channels)
    count = 0
    for line in rows:
        parts.append(packer.compress(b"\x00" + line))
        for _ in range(repeat - 1):
            parts.append(packer.compress(zeros))
        count += repeat
    if count != height:
        raise PngError("{} rows written, {} expected".format(count, height))
    parts.append(packer.flush())
    header = struct.pack(">IIBBBBB", width, height, 8, 6 if channels == 4 else 2, 0, 0, 0)
    return SIGNATURE + _chunk(b"IHDR", header) + _chunk(b"IDAT", b"".join(parts)) + _chunk(b"IEND", b"")


# ----- resizing ----------------------------------------------------------------------------------------

def _bands(source, target):
    """[(first, end)] of the source pixels each of target pixels covers, end exclusive, none empty."""
    return [(i * source // target, max(i * source // target + 1, (i + 1) * source // target)) for i in range(target)]


def smaller(picture, width, height, between=None):
    """The picture as width x height (each no larger than the picture's): each pixel the mean of those
    it covers, colours weighted by their alpha. Returns (channels, rows)."""
    channels = picture.channels
    columns = _bands(picture.width, width)
    lines = _bands(picture.height, height)
    rows_in = picture.rows(between)
    out = []
    for first, end in lines:
        total = None
        for _ in range(end - first):
            row = next(rows_in)
            if channels == 4:  # colours times their alpha, so a clear pixel adds no colour
                alpha = row[3::4]
                weighted = list(row)
                for c in range(3):
                    weighted[c::4] = list(map(mul, row[c::4], alpha))
                row = weighted
            else:
                row = list(row)
            total = row if total is None else list(map(add, total, row))
        sums = []
        counts = []
        lines_in = end - first
        for x0, x1 in columns:
            span = (x1 - x0) * lines_in
            for c in range(channels):
                sums.append(sum(total[x0 * channels + c:x1 * channels:channels]))
                counts.append(span)
        if channels == 4:
            # alpha weighted: each colour's sum over the alpha's sum
            alphas = sums[3::4]
            pixel = bytearray(len(sums))
            for c in range(3):
                pixel[c::4] = bytes(min(255, (value + a // 2) // a) if a else 0
                                    for value, a in zip(sums[c::4], alphas))
            pixel[3::4] = bytes(map(floordiv, map(add, alphas, [n // 2 for n in counts[3::4]]), counts[3::4]))
            out.append(bytes(pixel))
        else:
            halves = [n // 2 for n in counts]
            out.append(bytes(map(floordiv, map(add, sums, halves), counts)))
    return channels, out


_REPEATS = {}


def _repeated(row, channels, factor):
    """A row with each pixel repeated factor times."""
    if factor == 1:
        return row
    table = _REPEATS.get(factor)
    if table is None:
        table = _REPEATS[factor] = [bytes((value,)) * factor for value in range(256)]
    out = bytearray(len(row) * factor)
    for c in range(channels):
        out[c::channels] = b"".join(map(table.__getitem__, row[c::channels]))
    return bytes(out)


def fit_inside(width, height, box_width, box_height):
    """(width, height) of a picture made to fit inside a box, never larger than it was."""
    scale = min(box_width / width, box_height / height, 1.0)
    return max(1, int(width * scale + 0.5)), max(1, int(height * scale + 0.5))


def cover_plan(width, height, box_width, box_height):
    """How to keep a picture Kodi draws to cover a box: ("keep", w, h), ("smaller", w, h) when it is larger
    than it is drawn, or ("bigger", factor) for small pixel art drawn twice its size or more (each pixel
    repeated: Kodi's scaling then keeps its pixels crisp, and the file stays within its drawn size)."""
    scale = max(box_width / width, box_height / height)
    if scale < 1:
        return ("smaller", max(1, int(width * scale + 0.999)), max(1, int(height * scale + 0.999)))
    if scale >= 2:
        return ("bigger", int(scale))
    return ("keep", width, height)


def to_fit(data, box_width, box_height, between=None):
    """PNG bytes of a picture (PNG bytes) that fits inside the box, no larger than it was."""
    picture = Picture(data)
    width, height = fit_inside(picture.width, picture.height, box_width, box_height)
    if (width, height) == (picture.width, picture.height):
        return write(width, height, picture.channels, picture.rows(between))
    channels, rows = smaller(picture, width, height, between)
    return write(width, height, channels, rows)


def to_cover(data, box_width, box_height, between=None):
    """PNG bytes of a picture (PNG bytes) kept for a box it is drawn to cover (cover_plan)."""
    picture = Picture(data)
    plan = cover_plan(picture.width, picture.height, box_width, box_height)
    if plan[0] == "smaller":
        channels, rows = smaller(picture, plan[1], plan[2], between)
        return write(plan[1], plan[2], channels, rows)
    if plan[0] == "bigger":
        factor = plan[1]
        channels = picture.channels
        rows = (_repeated(row, channels, factor) for row in picture.rows(between))
        return write(picture.width * factor, picture.height * factor, channels, rows, repeat=factor)
    return write(picture.width, picture.height, picture.channels, picture.rows(between))
