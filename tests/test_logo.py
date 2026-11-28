import io

import pytest
from PIL import Image

from kodyfin import logo


def png(image):
    buffer = io.BytesIO()
    image.save(buffer, format="PNG")
    return buffer.getvalue()


def logo_like(fill, mode="RGBA"):
    """A 'logo': coloured shape on a transparent canvas."""
    image = Image.new("RGBA", (120, 40), (0, 0, 0, 0))
    for x in range(10, 110):
        for y in range(10, 30):
            image.putpixel((x, y), fill)
    return image if mode == "RGBA" else image.convert(mode)


@pytest.mark.parametrize("fill, dark", [
    ((40, 40, 45, 255), True),      # charcoal logo: vanishes on our ground
    ((245, 245, 245, 255), False),  # white logo
    ((230, 180, 40, 255), False),   # gold logo
    ((120, 20, 20, 255), True),     # deep red reads as dark
])
def test_dark_and_light_logos(fill, dark):
    assert logo.is_dark(png(logo_like(fill))) is dark


def test_transparent_pixels_do_not_count():
    # Black transparent canvas around a white shape: still a light logo.
    assert logo.luminance(png(logo_like((255, 255, 255, 255)))) > 0.95


def test_palette_with_transparency_and_rgb():
    palette = logo_like((30, 30, 30, 255)).convert("P")
    assert logo.is_dark(png(palette))
    rgb = Image.new("RGB", (32, 32), (250, 250, 250))
    assert not logo.is_dark(png(rgb))


def test_every_png_filter_is_undone():
    # A gradient makes the encoder use Sub, Up, Average and Paeth rows.
    image = Image.new("RGB", (64, 64))
    for x in range(64):
        for y in range(64):
            image.putpixel((x, y), (x * 4, y * 4, (x + y) * 2))
    expected = sum(0.2126 * x * 4 + 0.7152 * y * 4 + 0.0722 * (x + y) * 2 for x in range(64) for y in range(64))
    assert logo.luminance(png(image)) == pytest.approx(expected / (64 * 64) / 255, abs=1e-6)


def test_not_a_png():
    assert logo.luminance(b"GIF89a....") is None
    assert not logo.is_dark(b"")
