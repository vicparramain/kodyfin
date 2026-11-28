"""Build the TV skin's fonts and textures from the mockups' values.

Usage: python tools/skin_assets.py [fonts] [textures]   (both by default)

fonts         static instances of the variable Google Fonts (OFL) the skin
              bundles, since Kodi cannot pick axes of a variable font
textures      masks, 9-slice shapes, focus rings, shadows, scrims and icons,
              drawn from the mockups' CSS and SVG (Kodi renders neither)

Everything is written into addons/skin.kodyfin.tv. Run it again after
changing a value here; the output is deterministic.
"""

import sys
import urllib.parse
import urllib.request
from pathlib import Path

import numpy as np
from fontTools.ttLib import TTFont
from fontTools.varLib import instancer
from PIL import Image, ImageDraw, ImageFilter

REPO = Path(__file__).resolve().parent.parent
SKIN = REPO / "addons" / "skin.kodyfin.tv"
FONTS = SKIN / "fonts"
MEDIA = SKIN / "media"
CACHE = REPO / "build" / "font-src"
SS = 8  # supersampling factor for antialiased shapes

# ----- fonts -----------------------------------------------------------------

GOOGLE_FONTS = "https://raw.githubusercontent.com/google/fonts/main/ofl/"
FONT_SOURCES = {
    "archivo": ("Archivo[wdth,wght].ttf", "Archivo"),
    "inter": ("Inter[opsz,wght].ttf", "Inter"),
    "jetbrainsmono": ("JetBrainsMono[wght].ttf", "JetBrainsMono"),
}
# Values from the mockups. Google Fonts pins Inter's opsz at its default, 14.
INSTANCES = [
    ("archivo", "Archivo-ExpandedExtraBold.ttf", {"wdth": 125, "wght": 800}),
    ("inter", "Inter-Regular.ttf", {"opsz": 14, "wght": 400}),
    ("inter", "Inter-Medium.ttf", {"opsz": 14, "wght": 500}),
    ("inter", "Inter-SemiBold.ttf", {"opsz": 14, "wght": 600}),
    ("inter", "Inter-Bold.ttf", {"opsz": 14, "wght": 700}),
    ("jetbrainsmono", "JetBrainsMono-Medium.ttf", {"wght": 500}),
    ("jetbrainsmono", "JetBrainsMono-SemiBold.ttf", {"wght": 600}),
]


def fetch(family, name):
    CACHE.mkdir(parents=True, exist_ok=True)
    target = CACHE / f"{family}-{name}"
    if not target.exists():
        url = GOOGLE_FONTS + family + "/" + urllib.parse.quote(name)
        with urllib.request.urlopen(url, timeout=120) as response:
            target.write_bytes(response.read())
    return target


def build_fonts():
    FONTS.mkdir(parents=True, exist_ok=True)
    for family, (source, label) in FONT_SOURCES.items():
        licence = fetch(family, "OFL.txt").read_text(encoding="utf-8")
        (FONTS / f"OFL-{label}.txt").write_text(licence, encoding="utf-8", newline="\n")
    for family, output, axes in INSTANCES:
        font = TTFont(fetch(family, FONT_SOURCES[family][0]))
        static = instancer.instantiateVariableFont(font, axes)
        static.save(FONTS / output)
        print(f"font  {output:32} {(FONTS / output).stat().st_size // 1024} KB")


# ----- drawing helpers ---------------------------------------------------------

def white(mask):
    """White RGBA image whose alpha is the given L mask."""
    image = Image.new("RGBA", mask.size, (255, 255, 255, 0))
    image.putalpha(mask)
    return image


def downsample(mask, size):
    return mask.resize(size, Image.LANCZOS)


def rounded_mask(w, h, r, inset=0.0):
    mask = Image.new("L", (w * SS, h * SS), 0)
    ImageDraw.Draw(mask).rounded_rectangle(
        [inset * SS, inset * SS, (w - inset) * SS - 1, (h - inset) * SS - 1], radius=r * SS, fill=255)
    return downsample(mask, (w, h))


def save(image, relative):
    path = MEDIA / relative
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, optimize=True)
    return path


def gradient_strip(stops, length, vertical, color=(10, 11, 14)):
    """1-px strip with alpha stops [(pos 0..1, alpha 0..1)], stretched by Kodi."""
    positions = [p for p, _ in stops]
    alphas = [a for _, a in stops]
    t = (np.arange(length) + 0.5) / length
    alpha = (np.interp(t, positions, alphas) * 255).round().astype(np.uint8)
    rgba = np.zeros((length, 4), np.uint8)
    rgba[:, :3] = color
    rgba[:, 3] = alpha
    image = Image.fromarray(rgba.reshape((length, 1, 4)) if vertical else rgba.reshape((1, length, 4)), "RGBA")
    return image


def shadow(pad, sigma, alpha, radius=12, core=64):
    """9-slice soft shadow: a blurred rounded rectangle with `pad` px of blur around it."""
    size = core + 2 * pad
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).rounded_rectangle([pad, pad, pad + core - 1, pad + core - 1], radius=radius,
                                           fill=int(255 * alpha))
    mask = mask.filter(ImageFilter.GaussianBlur(sigma))
    image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    image.putalpha(mask)
    return image


# ----- icons (24-unit viewBox, strokes as in the mockups' SVG) ---------------------

def icon(size, strokes, width=1.8, fills=()):
    """Draw an icon given in the mockups' 24x24 SVG units.

    strokes: list of ("line", [(x, y), ...]) polylines, ("circle", cx, cy, r) and
    ("rect", x, y, w, h, rx) outlines; fills: list of polygons. Round caps and joins.
    """
    scale = size * SS / 24
    mask = Image.new("L", (size * SS, size * SS), 0)
    draw = ImageDraw.Draw(mask)
    w = width * scale

    def dot(x, y):
        draw.ellipse([x * scale - w / 2, y * scale - w / 2, x * scale + w / 2, y * scale + w / 2], fill=255)

    for shape in strokes:
        kind = shape[0]
        if kind == "line":
            points = [(x * scale, y * scale) for x, y in shape[1]]
            draw.line(points, fill=255, width=round(w))
            for x, y in shape[1]:
                dot(x, y)
        elif kind == "circle":
            _, cx, cy, r = shape
            draw.ellipse([(cx - r) * scale - w / 2, (cy - r) * scale - w / 2,
                          (cx + r) * scale + w / 2, (cy + r) * scale + w / 2], outline=255, width=round(w))
        elif kind == "rect":
            _, x, y, rw, rh, rx = shape
            draw.rounded_rectangle([x * scale - w / 2, y * scale - w / 2, (x + rw) * scale + w / 2,
                                    (y + rh) * scale + w / 2], radius=rx * scale + w / 2, outline=255,
                                   width=round(w))
    for polygon in fills:
        draw.polygon([(x * scale, y * scale) for x, y in polygon], fill=255)
    return white(downsample(mask, (size, size)))


ICONS = {
    "search": [("circle", 11, 11, 6.5), ("line", [(16, 16), (20.5, 20.5)])],
    "home": [("line", [(3.5, 10.5), (12, 4), (20.5, 10.5)]), ("line", [(5.5, 9.5), (5.5, 20), (18.5, 20), (18.5, 9.5)]),
             ("line", [(10, 20), (10, 14.5), (14, 14.5), (14, 20)])],
    "movies": [("rect", 3, 4, 18, 16, 2.5), ("line", [(7.5, 4), (7.5, 20)]), ("line", [(16.5, 4), (16.5, 20)]),
               ("line", [(3, 9), (7.5, 9)]), ("line", [(3, 15), (7.5, 15)]), ("line", [(16.5, 9), (21, 9)]),
               ("line", [(16.5, 15), (21, 15)])],
    "shows": [("rect", 2.5, 7, 19, 13, 2.5), ("line", [(8, 3), (12, 7), (16, 3)])],
    "settings": [("line", [(4, 7), (13, 7)]), ("line", [(17, 7), (20, 7)]), ("line", [(4, 12), (7, 12)]),
                 ("line", [(11, 12), (20, 12)]), ("line", [(4, 17), (15, 17)]), ("line", [(19, 17), (20, 17)]),
                 ("circle", 15, 7, 2), ("circle", 9, 12, 2), ("circle", 17, 17, 2)],
}
STAR = [(12, 3.2), (14.6, 8.7), (20.6, 9.4), (16.1, 13.5), (17.3, 19.4), (12, 16.5), (6.7, 19.4), (7.9, 13.5),
        (3.4, 9.4), (9.4, 8.7)]


def build_textures():
    save(Image.new("RGBA", (8, 8), (255, 255, 255, 255)), "white.png")

    # Rounded masks for artwork (Kodi's diffuse stretches a mask to the control size).
    for name, (w, h, r) in {"poster": (150, 225, 12), "card": (352, 198, 14), "tile": (300, 225, 12),
                            "genre": (240, 120, 14)}.items():
        save(white(rounded_mask(w, h, r)), f"masks/{name}.png")

    # Card progress bar: the bottom 6 px of the card's rounded mask, so the bar follows
    # the corners as CSS overflow does. Kodi's progress control takes no mask, so the
    # track gets the whole strip and the fill its rounded left end.
    strip = rounded_mask(352, 198, 14).crop((0, 192, 352, 198))
    save(white(strip), "shapes/card-bar-track.png")
    save(white(strip.crop((0, 0, 14, 6))), "shapes/card-bar-left.png")
    # Fill as tall as the track: Kodi centres a taller fill on the track and it sticks out.
    save(Image.new("RGBA", (8, 6), (255, 255, 255, 255)), "shapes/card-bar-fill.png")

    # 9-slice fills, coloured in the skin with colordiffuse. Border = radius + 2.
    for r in (5, 6, 12, 14, 20, 28, 32):
        size = 2 * (r + 2) + 8
        save(white(rounded_mask(size, size, r)), f"shapes/r{r}.png")
    save(white(rounded_mask(12, 6, 3)), "shapes/bar.png")

    # Outlines (9-slice): badge (1.5 px, r5) and outlined button (1.5 px, r14).
    for name, r, line in (("outline-r5", 5, 1.5), ("outline-r14", 14, 1.5), ("outline-r12", 12, 1.5),
                          ("outline-r22", 22, 1.5)):
        size = 2 * (r + 2) + 8
        outer = np.asarray(rounded_mask(size, size, r), np.int16)
        inner = np.asarray(rounded_mask(size, size, max(r - line, 0), inset=line), np.int16)
        save(white(Image.fromarray(np.clip(outer - inner, 0, 255).astype(np.uint8), "L")), f"shapes/{name}.png")

    # Focus ring: 4 px white ring outside the artwork's corner radius (9-slice, border = r + 6).
    for r in (12, 14, 22, 56):
        size = 2 * (r + 6) + 8
        outer = np.asarray(rounded_mask(size, size, r + 4), np.int16)
        inner = np.asarray(rounded_mask(size, size, r, inset=4), np.int16)
        save(white(Image.fromarray(np.clip(outer - inner, 0, 255).astype(np.uint8), "L")), f"shapes/ring-r{r}.png")

    # Shadows (9-slice): focused card "0 28px 56px rgba(0,0,0,.6)", resting "0 10px 24px rgba(0,0,0,.35)".
    save(shadow(pad=84, sigma=28, alpha=0.6), "shadows/focus.png")
    save(shadow(pad=36, sigma=12, alpha=0.35), "shadows/rest.png")

    # Scrims and overlays (stretched strips).
    save(gradient_strip([(0, 1.0), (0.28, 0.8), (1, 0)], 256, vertical=False), "scrims/hero-left.png")
    save(gradient_strip([(0, 0), (0.55, 0.85), (1, 1.0)], 256, vertical=True), "scrims/hero-bottom.png")
    save(gradient_strip([(0, 0), (0.40, 0), (1, 0.7)], 256, vertical=True, color=(0, 0, 0)), "scrims/card.png")
    save(gradient_strip([(0, 0), (0.45, 0), (1, 0.68)], 256, vertical=True, color=(0, 0, 0)), "scrims/poster.png")
    save(gradient_strip([(0, 0.55), (1, 0)], 64, vertical=False, color=(0, 0, 0)), "scrims/rail-shadow.png")

    # Rail avatar: 44 px circle, fill #1C1F26, 1.5 px border #2E323B.
    big = Image.new("RGBA", (44 * SS, 44 * SS), (0, 0, 0, 0))
    ImageDraw.Draw(big).ellipse([0, 0, 44 * SS - 1, 44 * SS - 1], fill=(0x2E, 0x32, 0x3B, 255))
    ImageDraw.Draw(big).ellipse([1.5 * SS, 1.5 * SS, (44 - 1.5) * SS - 1, (44 - 1.5) * SS - 1],
                                fill=(0x1C, 0x1F, 0x26, 255))
    save(big.resize((44, 44), Image.LANCZOS), "rail/avatar.png")

    for name, shapes in ICONS.items():
        save(icon(32, shapes), f"icons/{name}.png")
    save(icon(22, [], fills=[STAR]), "icons/star.png")
    save(icon(20, [("line", [(5, 12), (19, 12)]), ("line", [(13, 6), (19, 12), (13, 18)])], width=2),
         "icons/arrow-right.png")
    # Busy spinner: a 270 degree arc, 4 px wide, rotated by the skin.
    arc = Image.new("L", (64 * SS, 64 * SS), 0)
    ImageDraw.Draw(arc).arc([2 * SS, 2 * SS, 62 * SS - 1, 62 * SS - 1], start=-90, end=180, fill=255, width=4 * SS)
    save(white(downsample(arc, (64, 64))), "icons/spinner.png")
    skin_icon()
    print("textures written to", MEDIA)


def skin_icon():
    """Add-on icon: a white K in the display font with an accent dot, on the ground colour."""
    from PIL import ImageFont
    size = 256
    image = Image.new("RGB", (size, size), (0x0A, 0x0B, 0x0E))
    draw = ImageDraw.Draw(image)
    font = ImageFont.truetype(str(FONTS / "Archivo-ExpandedExtraBold.ttf"), 150)
    box = draw.textbbox((0, 0), "K", font=font)
    x = (size - (box[2] - box[0])) / 2 - box[0] - 14
    y = (size - (box[3] - box[1])) / 2 - box[1]
    draw.text((x, y), "K", font=font, fill=(0xF4, 0xF5, 0xF7))
    draw.ellipse([182, 160, 214, 192], fill=(0x5E, 0xE6, 0xB8))
    path = SKIN / "resources" / "icon.png"
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, optimize=True)


def main():
    steps = sys.argv[1:] or ["fonts", "textures"]
    for step in steps:
        {"fonts": build_fonts, "textures": build_textures}[step]()


if __name__ == "__main__":
    main()
