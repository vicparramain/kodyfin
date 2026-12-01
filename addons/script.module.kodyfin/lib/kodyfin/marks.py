"""The services' marks drawn at 32 px (the skin's SourceMark: Mi lista's titles from elsewhere, the person
page's, Seguir viendo's service cards), made once from TMDb's w92 logo shrunk to 64 px and kept in the
plugin's profile (FOLDER), so the GUI only halves them.

Kodi 22 resizes nothing it caches and its GUI draws with no mipmaps: TMDb's w45 drawn at 32 px was soft
on the TV, its w92 broke thin strokes (Disney+'s arc, atresplayer's name). service.kodyfin makes a mark by
the background work's rules (resources/lib/marksservice.py); until its file exists a card takes w45
(file_of, providers.logo_url).

Plain Python, no Kodi imports: a PNG's decoding (8 bits a sample or fewer, not interlaced, as TMDb's logos
are), a bicubic resample in premultiplied alpha (PIL's, antialiased: Keys' a = -0.5 over twice the scale),
and a PNG's encoding, with zlib. A logo of any other kind (a JPEG, a 16-bit or interlaced PNG) gets no mark
of its own: the cards keep w45 for it.
"""

import os
import re
import struct
import zlib

FOLDER = "marks"  # in the plugin's profile
SIZE = 64  # px, twice the mark's 32
SOURCE = "w92"  # TMDb's logo size it is made from
IMAGES = "https://image.tmdb.org/t/p/"
NAME = re.compile(r"^/([A-Za-z0-9_-]{1,64})\.png$")
SIGNATURE = b"\x89PNG\r\n\x1a\n"
CHANNELS = {0: 1, 2: 3, 3: 1, 4: 2, 6: 4}  # PNG colour type: samples a pixel
ROWS_A_STEP = 16  # rows resampled between two calls of between()
LIMIT = 1024  # px a side: anything larger is not a logo of TMDb's w92


class MarkError(ValueError):
    """A picture this cannot read: no PNG, or one of a kind TMDb's logos are not."""


def name_of(path):
    """The file a logo's mark is kept in, from its TMDb path ("/abc.png": "abc.png"), or None for a logo
    no mark is made of (a JPEG, an odd path)."""
    found = NAME.match(path or "")
    return found.group(1) + ".png" if found else None


def url_of(path):
    """The TMDb picture a mark is made from."""
    return IMAGES + SOURCE + path


def file_of(folder, path):
    """The mark's file when it exists, else None."""
    name = name_of(path)
    if not folder or not name:
        return None
    candidate = os.path.join(folder, name)
    return candidate if os.path.isfile(candidate) else None


def wanted(paths, folder):
    """The logos of paths (TMDb paths, in order, each once) that have no mark yet and can have one."""
    out = []
    for path in paths:
        if path and path not in out and name_of(path) and not file_of(folder, path):
            out.append(path)
    return out


# ----- PNG ------------------------------------------------------------------------------------------

def _chunks(data):
    if data[:8] != SIGNATURE:
        raise MarkError("not a PNG")
    at = 8
    while at + 8 <= len(data):
        length, kind = struct.unpack(">I4s", data[at:at + 8])
        body = data[at + 8:at + 8 + length]
        if len(body) != length:
            raise MarkError("cut short")
        yield kind, body
        at += 12 + length
        if kind == b"IEND":
            return
    raise MarkError("no end")


def _paeth(a, b, c):
    p = a + b - c
    pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
    if pa <= pb and pa <= pc:
        return a
    return b if pb <= pc else c


def _unfilter(raw, width, height, row_bytes, bpp):
    """The scanlines' bytes with PNG's filters undone (each row: its filter type, then its bytes)."""
    out = bytearray(row_bytes * height)
    previous = bytearray(row_bytes)
    at = 0
    for y in range(height):
        if at + 1 + row_bytes > len(raw):
            raise MarkError("cut short")
        kind = raw[at]
        line = bytearray(raw[at + 1:at + 1 + row_bytes])
        at += 1 + row_bytes
        if kind == 1:
            for i in range(bpp, row_bytes):
                line[i] = (line[i] + line[i - bpp]) & 255
        elif kind == 2:
            for i in range(row_bytes):
                line[i] = (line[i] + previous[i]) & 255
        elif kind == 3:
            for i in range(row_bytes):
                left = line[i - bpp] if i >= bpp else 0
                line[i] = (line[i] + ((left + previous[i]) >> 1)) & 255
        elif kind == 4:
            for i in range(row_bytes):
                left = line[i - bpp] if i >= bpp else 0
                corner = previous[i - bpp] if i >= bpp else 0
                line[i] = (line[i] + _paeth(left, previous[i], corner)) & 255
        elif kind != 0:
            raise MarkError("unknown filter")
        out[y * row_bytes:(y + 1) * row_bytes] = line
        previous = line
    return out


def decode(data):
    """(width, height, RGBA bytes) of a PNG of 8 bits a sample or fewer, not interlaced."""
    header = None
    palette = b""
    transparency = b""
    compressed = []
    for kind, body in _chunks(data):
        if kind == b"IHDR":
            header = struct.unpack(">IIBBBBB", body)
        elif kind == b"PLTE":
            palette = body
        elif kind == b"tRNS":
            transparency = body
        elif kind == b"IDAT":
            compressed.append(body)
    if header is None:
        raise MarkError("no header")
    width, height, depth, colour, _compression, _filtering, interlace = header
    if colour not in CHANNELS or interlace or not 0 < width <= LIMIT or not 0 < height <= LIMIT:
        raise MarkError("not a kind this reads")
    if depth not in ((1, 2, 4, 8) if colour in (0, 3) else (8,)):
        raise MarkError("not a depth this reads")
    channels = CHANNELS[colour]
    bits = depth * channels
    row_bytes = (width * bits + 7) // 8
    try:
        raw = zlib.decompress(b"".join(compressed))
    except zlib.error:
        raise MarkError("bad data") from None
    rows = _unfilter(raw, width, height, row_bytes, max(1, bits // 8))
    out = bytearray(width * height * 4)
    for y in range(height):
        line = rows[y * row_bytes:(y + 1) * row_bytes]
        if depth < 8:  # gray or palette indexes, several to a byte
            per = 8 // depth
            mask = (1 << depth) - 1
            samples = [(line[x // per] >> (8 - depth * (x % per + 1))) & mask for x in range(width)]
        else:
            samples = line
        for x in range(width):
            o = (y * width + x) * 4
            if colour == 6:
                out[o:o + 4] = samples[x * 4:x * 4 + 4]
            elif colour == 2:
                r, g, b = samples[x * 3:x * 3 + 3]
                alpha = 255
                if len(transparency) == 6 and struct.unpack(">HHH", transparency) == (r, g, b):
                    alpha = 0
                out[o:o + 4] = bytes((r, g, b, alpha))
            elif colour == 3:
                index = samples[x]
                if 3 * index + 3 > len(palette):
                    raise MarkError("index past the palette")
                out[o:o + 3] = palette[3 * index:3 * index + 3]
                out[o + 3] = transparency[index] if index < len(transparency) else 255
            elif colour == 4:
                value, alpha = samples[x * 2], samples[x * 2 + 1]
                out[o:o + 4] = bytes((value, value, value, alpha))
            else:
                value = samples[x] * 255 // ((1 << depth) - 1)
                alpha = 255
                if len(transparency) == 2 and struct.unpack(">H", transparency)[0] == samples[x]:
                    alpha = 0
                out[o:o + 4] = bytes((value, value, value, alpha))
    return width, height, bytes(out)


def encode(width, height, rgba):
    """A PNG of RGBA bytes (no filter, zlib at its best)."""
    lines = b"".join(b"\x00" + rgba[y * width * 4:(y + 1) * width * 4] for y in range(height))

    def chunk(kind, body):
        return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body) & 0xFFFFFFFF)

    return (SIGNATURE + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(lines, 9)) + chunk(b"IEND", b""))


# ----- the resample -----------------------------------------------------------------------------------

def _cubic(x):
    """Keys' cubic, a = -0.5 (PIL's bicubic)."""
    x = abs(x)
    if x < 1:
        return (1.5 * x - 2.5) * x * x + 1
    if x < 2:
        return ((-0.5 * x + 2.5) * x - 4) * x + 2
    return 0.0


def _weights(source, target):
    """Each target pixel's source pixels and weights, the kernel widened by the reduction (antialiased)."""
    scale = source / target
    stretch = max(scale, 1.0)
    support = 2.0 * stretch
    out = []
    for i in range(target):
        centre = (i + 0.5) * scale
        first = max(0, int(centre - support))
        last = min(source, int(centre + support) + 1)
        taps = [(j, _cubic((j + 0.5 - centre) / stretch)) for j in range(first, last)]
        taps = [(j, w) for j, w in taps if w]
        total = sum(w for _, w in taps) or 1.0
        out.append([(j, w / total) for j, w in taps])
    return out


def resize(width, height, rgba, size, between=None):
    """RGBA bytes resampled to size x size (a mark is drawn stretched to its square, as the skin does),
    in premultiplied alpha so no colour bleeds from transparent pixels. between(): called every
    ROWS_A_STEP rows, so a caller can give way (the GIL the plugin's calls share)."""
    # Premultiplied floats, row by row
    pixels = []
    for y in range(height):
        row = []
        for x in range(width):
            o = (y * width + x) * 4
            alpha = rgba[o + 3] / 255.0
            row.append((rgba[o] * alpha, rgba[o + 1] * alpha, rgba[o + 2] * alpha, rgba[o + 3]))
        pixels.append(row)
    across = _weights(width, size)
    down = _weights(height, size)
    wide = []
    for y, row in enumerate(pixels):
        line = []
        for taps in across:
            r = g = b = a = 0.0
            for j, w in taps:
                pr, pg, pb, pa = row[j]
                r += pr * w
                g += pg * w
                b += pb * w
                a += pa * w
            line.append((r, g, b, a))
        wide.append(line)
        if between and y % ROWS_A_STEP == ROWS_A_STEP - 1:
            between()
    out = bytearray(size * size * 4)
    for y, taps in enumerate(down):
        for x in range(size):
            r = g = b = a = 0.0
            for j, w in taps:
                pr, pg, pb, pa = wide[j][x]
                r += pr * w
                g += pg * w
                b += pb * w
                a += pa * w
            alpha = min(255.0, max(0.0, a))
            o = (y * size + x) * 4
            if alpha < 0.5:
                out[o:o + 4] = b"\x00\x00\x00\x00"
                continue
            factor = 255.0 / alpha
            out[o] = min(255, max(0, int(r * factor + 0.5)))
            out[o + 1] = min(255, max(0, int(g * factor + 0.5)))
            out[o + 2] = min(255, max(0, int(b * factor + 0.5)))
            out[o + 3] = int(alpha + 0.5)
        if between and y % ROWS_A_STEP == ROWS_A_STEP - 1:
            between()
    return bytes(out)


def make(data, between=None):
    """A mark's PNG (SIZE px) from a logo's PNG; MarkError for a picture it cannot read."""
    width, height, rgba = decode(data)
    return encode(SIZE, SIZE, resize(width, height, rgba, SIZE, between))


AGENT = "kodyfin (Kodi)"
TIMEOUT = 15.0
MAX_BYTES = 512 * 1024  # TMDb's w92 logos weigh a few kB


def fetch(path, timeout=TIMEOUT):
    """The w92 logo's bytes from TMDb (one request); OSError when it fails or is no picture of its size."""
    import urllib.parse
    from . import transport  # not http.client (kodyfin.transport says why)
    parts = urllib.parse.urlsplit(url_of(path))
    connection = transport.Connection(parts.scheme, parts.hostname, parts.port, timeout=timeout)
    try:
        connection.request("GET", parts.path, headers={"Accept": "image/png", "User-Agent": AGENT})
        response = connection.getresponse()
        status, body = response.status, response.read()
    finally:
        connection.close()
    if status != 200:
        raise OSError("TMDb's image: HTTP {}".format(status))
    if len(body) > MAX_BYTES:
        raise OSError("TMDb's image: {} bytes".format(len(body)))
    return body


def keep(folder, path, data):
    """Write a mark's file, through a temporary one: a card may look for it meanwhile."""
    os.makedirs(folder, exist_ok=True)
    target = os.path.join(folder, name_of(path))
    temporary = "{}.{}.tmp".format(target, os.getpid())
    with open(temporary, "wb") as stored:
        stored.write(data)
    os.replace(temporary, target)
    return target
