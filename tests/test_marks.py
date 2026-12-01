"""The services' marks (kodyfin.marks): a logo's PNG read in plain Python, shrunk to 64 px and written again."""
import io
import struct
import zlib

import pytest
from PIL import Image

from kodyfin import marks


def png(image, **options):
    out = io.BytesIO()
    image.save(out, "PNG", **options)
    return out.getvalue()


def logo(mode="RGBA", size=(92, 92)):
    """An invented logo: a ring and a bar on a field, edges at every angle."""
    image = Image.new("RGBA", size, (229, 9, 20, 255))
    for y in range(size[1]):
        for x in range(size[0]):
            dx, dy = x - size[0] / 2, y - size[1] / 2
            if 18 ** 2 < dx * dx + dy * dy < 30 ** 2 or abs(x - y) < 3:
                image.putpixel((x, y), (255, 255, 255, 255))
            elif x < 6:
                image.putpixel((x, y), (40, 200, 90, 0))  # transparent, with a colour that must not bleed
    return image.convert(mode) if mode != "RGBA" else image


def rgba_of(image):
    return image.convert("RGBA").tobytes()


@pytest.mark.parametrize("mode,options", [
    ("RGBA", {}), ("RGB", {}), ("L", {}), ("LA", {}), ("P", {}), ("P", {"bits": 4}), ("1", {}),
])
def test_a_png_of_each_kind_reads_as_pillow_reads_it(mode, options):
    image = logo(mode)
    if mode == "P" and options.get("bits") == 4:
        image = logo("RGB").quantize(16)
    width, height, rgba = marks.decode(png(image, **options))
    assert (width, height) == image.size
    assert rgba == rgba_of(Image.open(io.BytesIO(png(image, **options))))


def test_a_palette_with_transparency_keeps_it():
    image = logo("RGBA").quantize(32, method=Image.Quantize.FASTOCTREE)
    data = png(image)
    _, _, rgba = marks.decode(data)
    assert rgba == rgba_of(Image.open(io.BytesIO(data)))


def filtered_png(image):
    """An RGBA PNG whose rows take PNG's five filters in turn, as Pillow writes none of them by itself."""
    width, height = image.size
    raw = image.tobytes()
    bpp, row_bytes = 4, width * 4
    out = bytearray()
    previous = bytearray(row_bytes)
    for y in range(height):
        line = raw[y * row_bytes:(y + 1) * row_bytes]
        kind = y % 5
        out.append(kind)
        for i in range(row_bytes):
            left = line[i - bpp] if i >= bpp else 0
            up = previous[i]
            corner = previous[i - bpp] if i >= bpp else 0
            predictor = (0, left, up, (left + up) >> 1, marks._paeth(left, up, corner))[kind]
            out.append((line[i] - predictor) & 255)
        previous = bytearray(line)

    def chunk(kind, body):
        return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body) & 0xFFFFFFFF)

    return (marks.SIGNATURE + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
            + chunk(b"IDAT", zlib.compress(bytes(out))) + chunk(b"IEND", b""))


def test_every_filter_is_undone():
    image = logo()
    assert marks.decode(filtered_png(image)) == (92, 92, image.tobytes())


def test_what_it_writes_pillow_reads_back():
    image = logo()
    data = marks.encode(92, 92, image.tobytes())
    assert Image.open(io.BytesIO(data)).convert("RGBA").tobytes() == image.tobytes()


def test_a_mark_is_64_px_and_as_pillows_bicubic():
    image = logo()
    calls = []
    made = Image.open(io.BytesIO(marks.make(png(image), between=lambda: calls.append(1))))
    assert made.size == (64, 64) and made.mode == "RGBA"
    assert calls  # it gave way along the way
    # Pillow's bicubic in premultiplied alpha, its own way of shrinking
    expected = image.convert("RGBa").resize((64, 64), Image.BICUBIC).convert("RGBA")
    ours, theirs = made.tobytes(), expected.tobytes()
    opaque = [(i, i + 4) for i in range(0, len(ours), 4) if ours[i + 3] > 200 and theirs[i + 3] > 200]
    difference = sum(abs(a - b) for start, end in opaque for a, b in zip(ours[start:end], theirs[start:end]))
    assert difference / (len(opaque) * 4) < 2.0


def test_no_colour_bleeds_from_transparent_pixels():
    made = Image.open(io.BytesIO(marks.make(png(logo()))))
    # The left edge: the transparent green column meets the red field, and the red stays red
    for y in range(10, 54):
        r, g, b, a = made.getpixel((4, y))
        if a > 64:
            assert g < 60 and r > 150


def test_pictures_it_cannot_read_are_refused():
    rgb = logo("RGB")
    with pytest.raises(marks.MarkError):
        marks.decode(b"\xff\xd8\xff\xe0 a JPEG")
    with pytest.raises(marks.MarkError):
        marks.decode(_interlaced(rgb))
    with pytest.raises(marks.MarkError):
        marks.decode(png(Image.new("I;16", (8, 8))))
    with pytest.raises(marks.MarkError):
        marks.decode(png(rgb)[:200])


def _interlaced(image):
    """Pillow writes no interlaced PNG: the same header with its interlace flag set is refused all the same."""
    data = bytearray(png(image))
    header = data[16:29]
    header[12] = 1
    data[16:29] = header
    data[29:33] = struct.pack(">I", zlib.crc32(b"IHDR" + bytes(header)) & 0xFFFFFFFF)
    return bytes(data)


def test_names_files_and_what_is_wanted(tmp_path):
    assert marks.name_of("/pbpMk2JmcoNnQwx5JGpXngfoWtp.png") == "pbpMk2JmcoNnQwx5JGpXngfoWtp.png"
    assert marks.name_of("/netflix.jpg") is None and marks.name_of("../x.png") is None and marks.name_of("") is None
    assert marks.url_of("/n.png") == "https://image.tmdb.org/t/p/w92/n.png"
    assert marks.file_of(str(tmp_path), "/n.png") is None
    assert marks.wanted(["/n.png", "/n.png", "/d.jpg", "", "/p.png"], str(tmp_path)) == ["/n.png", "/p.png"]
    kept = marks.keep(str(tmp_path / marks.FOLDER), "/n.png", b"png")
    assert marks.file_of(str(tmp_path / marks.FOLDER), "/n.png") == kept
    assert marks.wanted(["/n.png", "/p.png"], str(tmp_path / marks.FOLDER)) == ["/p.png"]
