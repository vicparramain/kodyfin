"""Does a clear logo vanish where it is drawn: too dark for our dark ground, or too light for Claro's
light one? Measured from a small PNG.

Pure Python with zlib only, because Kodi's Python has no imaging library.
Logos are requested as small PNGs from the server, so this stays fast.
"""

import struct
import zlib

# Mean luma of the opaque pixels below which a logo vanishes on the dark ground colour, and above
# which it vanishes on Claro's light page (#EDEFF3, luma 0.94): about as far from each ground.
DARK = 0.30
LIGHT = 0.65

_SIGNATURE = b"\x89PNG\r\n\x1a\n"
_CHANNELS = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}


def _unfilter(kind, line, previous, bpp):
    if kind == 1:  # Sub
        for x in range(bpp, len(line)):
            line[x] = (line[x] + line[x - bpp]) & 255
    elif kind == 2:  # Up
        for x in range(len(line)):
            line[x] = (line[x] + previous[x]) & 255
    elif kind == 3:  # Average
        for x in range(len(line)):
            left = line[x - bpp] if x >= bpp else 0
            line[x] = (line[x] + ((left + previous[x]) >> 1)) & 255
    elif kind == 4:  # Paeth
        for x in range(len(line)):
            a = line[x - bpp] if x >= bpp else 0
            b = previous[x]
            c = previous[x - bpp] if x >= bpp else 0
            p = a + b - c
            pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
            line[x] = (line[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255


def luminance(png):
    """Mean luma (0-1) of a PNG's pixels, weighted by alpha. None if unreadable.

    Handles 8-bit grey, grey+alpha, RGB, RGBA and palette images without interlacing,
    which is what the server sends for format=Png.
    """
    if not png or png[:8] != _SIGNATURE:
        return None
    position, data, palette, alphas = 8, [], [], b""
    header = None
    while position + 8 <= len(png):
        length, kind = struct.unpack(">I4s", png[position:position + 8])
        chunk = png[position + 8:position + 8 + length]
        position += 12 + length
        if kind == b"IHDR":
            header = struct.unpack(">IIBBBBB", chunk)
        elif kind == b"PLTE":
            palette = [chunk[i:i + 3] for i in range(0, len(chunk), 3)]
        elif kind == b"tRNS":
            alphas = chunk
        elif kind == b"IDAT":
            data.append(chunk)
        elif kind == b"IEND":
            break
    if not header:
        return None
    width, height, depth, colour, _, _, interlace = header
    if depth != 8 or interlace or colour not in _CHANNELS:
        return None
    channels = _CHANNELS[colour]
    stride = width * channels
    try:
        raw = zlib.decompress(b"".join(data))
    except zlib.error:
        return None

    total = weight = 0.0
    previous = bytearray(stride)
    offset = 0
    for _ in range(height):
        line = bytearray(raw[offset + 1:offset + 1 + stride])
        _unfilter(raw[offset], line, previous, channels)
        offset += 1 + stride
        previous = line
        for x in range(0, stride, channels):
            if colour == 6:
                r, g, b, a = line[x], line[x + 1], line[x + 2], line[x + 3]
            elif colour == 2:
                r, g, b, a = line[x], line[x + 1], line[x + 2], 255
            elif colour == 3:
                index = line[x]
                r, g, b = palette[index] if index < len(palette) else (0, 0, 0)
                a = alphas[index] if index < len(alphas) else 255
            elif colour == 4:
                r = g = b = line[x]
                a = line[x + 1]
            else:
                r = g = b = line[x]
                a = 255
            total += (0.2126 * r + 0.7152 * g + 0.0722 * b) * a
            weight += a
    if not weight:
        return None
    return total / weight / 255.0


def is_dark(png):
    value = luminance(png)
    return value is not None and value < DARK
