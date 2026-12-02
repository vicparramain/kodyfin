"""kodyfin.pngscale: PNG read, resized and written with zlib alone, checked against Pillow."""

import io
import os
import random
import sys

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "addons", "script.module.kodyfin", "lib"))

from kodyfin import pngscale  # noqa: E402

Image = pytest.importorskip("PIL.Image")


def picture(width, height, seed=1, alpha=False):
    rng = random.Random(seed)
    mode = "RGBA" if alpha else "RGB"
    image = Image.new(mode, (width, height))
    pixels = [tuple(rng.randrange(256) for _ in range(len(mode))) for _ in range(width * height)]
    image.putdata(pixels)
    return image


def encoded(image, **options):
    out = io.BytesIO()
    image.save(out, "PNG", **options)
    return out.getvalue()


def rgba_rows(image):
    """Pillow's pixels as RGB or RGBA rows, as pngscale gives them."""
    mode = "RGBA" if image.mode in ("RGBA", "LA", "PA") or "transparency" in image.info else "RGB"
    converted = image.convert(mode)
    width = converted.size[0]
    data = converted.tobytes()
    step = width * len(mode)
    return mode, [data[i:i + step] for i in range(0, len(data), step)]


@pytest.mark.parametrize("make", [
    lambda: picture(37, 23),
    lambda: picture(19, 11, alpha=True),
    lambda: picture(17, 9).convert("L"),
    lambda: picture(17, 9, alpha=True).convert("LA"),
    lambda: picture(33, 14).quantize(256),
    lambda: picture(33, 14).quantize(16),
    lambda: picture(33, 14).quantize(4),
    lambda: picture(33, 14).quantize(2),
])
def test_reads_every_kind_as_pillow_does(make):
    image = make()
    for options in ({}, {"optimize": True}):
        data = encoded(image, **options)
        read = pngscale.Picture(data)
        mode, expected = rgba_rows(image)
        assert read.channels == len(mode)
        assert list(read.rows()) == expected


def test_reads_palette_transparency():
    image = picture(12, 7).quantize(8)
    data = encoded(image, transparency=3)
    read = pngscale.Picture(data)
    assert read.channels == 4
    assert list(read.rows()) == rgba_rows(Image.open(io.BytesIO(data)))[1]


def test_reads_every_filter():
    """Pillow's optimiser picks Sub, Up, Average and Paeth by rows; a smooth picture uses them all."""
    image = Image.new("RGB", (64, 40))
    image.putdata([((x * 4) % 256, (y * 6) % 256, (x * y) % 256) for y in range(40) for x in range(64)])
    data = encoded(image, optimize=True)
    assert list(pngscale.Picture(data).rows()) == rgba_rows(image)[1]


def test_reads_interlaced_and_sixteen_bits(tmp_path):
    image = picture(21, 13)
    # An Adam7 picture written here, from the same pixels, as a PNG encoder would
    width, height = image.size
    raw = image.tobytes()
    import struct
    import zlib
    body = bytearray()
    for x0, y0, dx, dy in pngscale.ADAM7:
        xs = range(x0, width, dx)
        for y in range(y0, height, dy):
            if not len(xs):
                continue
            body += b"\x00" + b"".join(raw[(y * width + x) * 3:(y * width + x) * 3 + 3] for x in xs)
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 1)
    data = pngscale.SIGNATURE + pngscale._chunk(b"IHDR", header) + pngscale._chunk(b"IDAT", zlib.compress(bytes(body))) \
        + pngscale._chunk(b"IEND", b"")
    assert list(pngscale.Picture(data).rows()) == rgba_rows(image)[1]
    # Sixteen bits a sample: the high byte kept
    deep = Image.new("I;16", (9, 5))
    deep.putdata([(i * 2311) % 65536 for i in range(45)])
    path = tmp_path / "deep.png"
    deep.save(path)
    rows = list(pngscale.Picture(path.read_bytes()).rows())
    values = [(i * 2311) % 65536 >> 8 for i in range(45)]
    assert [row[0::3] for row in rows] == [bytes(values[y * 9:(y + 1) * 9]) for y in range(5)]


def test_smaller_is_the_mean_of_what_each_pixel_covers():
    image = picture(40, 30, seed=4)
    data = pngscale.to_fit(encoded(image), 20, 20)
    out = Image.open(io.BytesIO(data))
    assert out.size == (20, 15)
    expected = image.reduce(2)
    worst = max(abs(a - b) for a, b in zip(out.convert("RGB").tobytes(), expected.tobytes()))
    assert worst <= 1


def test_smaller_weighs_colours_by_alpha():
    image = Image.new("RGBA", (2, 1))
    image.putdata([(255, 0, 0, 255), (0, 255, 0, 0)])  # red beside a clear green
    out = Image.open(io.BytesIO(pngscale.to_fit(encoded(image), 1, 1)))
    assert out.getpixel((0, 0)) == (255, 0, 0, 128)


def test_never_larger_and_kept_when_it_fits():
    image = picture(30, 20)
    out = Image.open(io.BytesIO(pngscale.to_fit(encoded(image), 440, 318)))
    assert out.size == (30, 20) and out.convert("RGB").tobytes() == image.tobytes()


def test_cover_plans():
    assert pngscale.cover_plan(256, 224, 1400, 820) == ("bigger", 5)
    assert pngscale.cover_plan(256, 224, 373, 210) == ("keep", 256, 224)
    assert pngscale.cover_plan(160, 144, 373, 210) == ("bigger", 2)
    assert pngscale.cover_plan(1920, 1080, 373, 210) == ("smaller", 374, 210)


def test_pixel_art_grows_by_whole_pixels():
    image = picture(16, 14, seed=7)
    out = Image.open(io.BytesIO(pngscale.to_cover(encoded(image), 373, 210)))
    assert out.size == (16 * 23, 14 * 23)
    assert out.resize((16, 14), Image.NEAREST).tobytes() == image.tobytes()
    assert out.getpixel((22, 22)) == image.getpixel((0, 0)) and out.getpixel((23, 0)) == image.getpixel((1, 0))


def test_between_stops_the_work():
    image = picture(30, 200)
    with pytest.raises(pngscale.Stopped):
        pngscale.to_fit(encoded(image), 10, 10, between=lambda rows: rows >= pngscale.BAND)


def test_refuses_what_is_no_png():
    with pytest.raises(pngscale.PngError):
        pngscale.Picture(b"GIF89a" + bytes(40))
    assert pngscale.size(b"nothing") is None
    assert pngscale.size(encoded(picture(7, 3))) == (7, 3)
