"""Draw the companion's launcher icon and TV banner in Kodyfin's look.

Usage: python -I tools/brand_assets.py

- Adaptive launcher icon: the skin's icon (kodyfin's tools/skin_assets.py, skin_icon: a white K in
  Archivo Expanded 800 with a mint dot on the ground colour). The background layer is the ground
  colour; the foreground layer holds the K and the dot, sized so the skin icon's whole square fills
  the adaptive icon's 72 dp visible area, which keeps both inside its 66 dp safe zone.
- TV banner, 320x180 at xhdpi (the Streamer's density): the "Kodyfin." wordmark in Archivo
  Expanded 800, its full stop in mint, on the ground colour.

Needs Pillow. The font (SIL OFL, licence beside it) is in tools/fonts.
"""

from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

REPO = Path(__file__).resolve().parent.parent
RES = REPO / "app" / "src" / "main" / "res"
FONT = REPO / "tools" / "fonts" / "Archivo-ExpandedExtraBold.ttf"

GROUND = (0x0A, 0x0B, 0x0E)
TEXT = (0xF4, 0xF5, 0xF7)
ACCENT = (0x5E, 0xE6, 0xB8)
SS = 4  # supersampling, then a Lanczos downsample for clean edges

# Adaptive icon layers are 108 dp; px per dp at each density
DENSITIES = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}


def skin_mark(size):
    """The skin icon's K and dot on a transparent square of `size` px (its 256 px drawing, scaled)."""
    scale = size / 256
    image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw = ImageDraw.Draw(image)
    font = ImageFont.truetype(str(FONT), round(150 * scale))
    box = draw.textbbox((0, 0), "K", font=font)
    x = (size - (box[2] - box[0])) / 2 - box[0] - 14 * scale
    y = (size - (box[3] - box[1])) / 2 - box[1]
    draw.text((x, y), "K", font=font, fill=TEXT + (255,))
    draw.ellipse([182 * scale, 160 * scale, 214 * scale, 192 * scale], fill=ACCENT + (255,))
    return image


def icon_foreground(px_per_dp):
    layer = round(108 * px_per_dp)
    visible = round(72 * px_per_dp)
    big = Image.new("RGBA", (layer * SS, layer * SS), (0, 0, 0, 0))
    mark = skin_mark(visible * SS)
    offset = (layer * SS - visible * SS) // 2
    big.alpha_composite(mark, (offset, offset))
    return big.resize((layer, layer), Image.LANCZOS)


def banner():
    w, h = 320 * SS, 180 * SS
    image = Image.new("RGB", (w, h), GROUND)
    draw = ImageDraw.Draw(image)
    size = 60 * SS
    font = ImageFont.truetype(str(FONT), size)
    # Fit "Kodyfin." to 82 % of the width
    while draw.textlength("Kodyfin.", font=font) > 0.82 * w:
        size -= SS
        font = ImageFont.truetype(str(FONT), size)
    word, dot = "Kodyfin", "."
    total = draw.textlength(word + dot, font=font)
    x = (w - total) / 2
    # Centre on the letters' ink, not the font's line box
    top, bottom = draw.textbbox((0, 0), word, font=font, anchor="ls")[1::2]
    baseline = (h - (bottom - top)) / 2 - top
    draw.text((x, baseline), word, font=font, fill=TEXT, anchor="ls")
    draw.text((x + draw.textlength(word, font=font), baseline), dot, font=font, fill=ACCENT, anchor="ls")
    return image.resize((320, 180), Image.LANCZOS)


# Kodyfin's start-up picture (kodyfin's tools/skin_assets.py, SPLASH_*): on a 1920x1080 screen the
# K at 184 px with its origin at 844 on the baseline at 603, the dot 36 px wide from (1024, 567).
# The pair's box below is centred on the screen, so the overlay that hides Google TV's home draws
# these two pictures centred, at their pixel size (drawable-nodpi), and matches Kodi's splash exactly.
SPLASH_FONT, SPLASH_ORIGIN = 184, (844, 603)
SPLASH_DOT = (1024, 567, 36)
SPLASH_BOX = (856, 473, 1064, 607)  # the K's ink and the dot; even sides, so centring is exact


def splash_masks():
    """The K and the dot as white shapes in the pair's box, drawn as the skin draws its start-up
    picture (masks at 8x, averaged down with BOX): the overlay tints them with the household's
    colours (the page's text and its accent), over its ground."""
    left, top, right, bottom = SPLASH_BOX
    w, h, ss = right - left, bottom - top, 8
    font = ImageFont.truetype(str(FONT), SPLASH_FONT * ss)
    k = Image.new("L", (w * ss, h * ss), 0)
    ImageDraw.Draw(k).text(((SPLASH_ORIGIN[0] - left) * ss, (SPLASH_ORIGIN[1] - top) * ss), "K", font=font,
                           fill=255, anchor="ls")
    x, y, size = SPLASH_DOT
    disc = Image.new("L", (size * ss, size * ss), 0)
    ImageDraw.Draw(disc).ellipse([0, 0, size * ss - 1, size * ss - 1], fill=255)
    dot = Image.new("L", (w, h), 0)
    dot.paste(disc.resize((size, size), Image.BOX), (x - left, y - top))
    white = Image.new("RGBA", (w, h), (255, 255, 255, 0))
    k_image, dot_image = white.copy(), white.copy()
    k_image.putalpha(k.resize((w, h), Image.BOX))
    dot_image.putalpha(dot)
    return k_image, dot_image


def save(image, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, optimize=True)
    print("wrote", path.relative_to(REPO), image.size)


def main():
    for name, factor in DENSITIES.items():
        save(icon_foreground(factor), RES / "mipmap-{}".format(name) / "ic_launcher_foreground.png")
    save(banner(), RES / "drawable-xhdpi" / "banner.png")
    k_image, dot_image = splash_masks()
    save(k_image, RES / "drawable-nodpi" / "splash_k.png")
    save(dot_image, RES / "drawable-nodpi" / "splash_dot.png")


if __name__ == "__main__":
    main()
