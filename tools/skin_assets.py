"""Build the TV skin's fonts and textures from the mockups' values.

Usage: python tools/skin_assets.py [fonts] [textures] [placeholders]   (all by default)

fonts         static instances of the variable Google Fonts (OFL) the skin
              bundles, since Kodi cannot pick axes of a variable font
textures      masks, 9-slice shapes, focus rings, shadows, scrims and icons,
              drawn from the mockups' CSS and SVG (Kodi renders neither)
placeholders  stand-in artwork from the mockups' gradients, for milestone 1
              only; real artwork comes from the server from milestone 2

Everything is written into addons/skin.kodyfin.tv. Run it again after
changing a value here; the output is deterministic.
"""

import re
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


# ----- placeholder artwork (milestone 1 only) ----------------------------------------

def parse_color(text):
    text = text.strip()
    if text.startswith("#"):
        return [int(text[i:i + 2], 16) / 255 for i in (1, 3, 5)] + [1.0]
    r, g, b, a = (float(v) for v in re.findall(r"[\d.]+", text))
    return [r / 255, g / 255, b / 255, a]


def parse_stops(text):
    """'#16243f 0%, rgba(1,2,3,.5) 28%' -> positions and premultiplied colours."""
    stops = re.findall(r"((?:#[0-9a-fA-F]{6})|(?:rgba\([^)]*\)))\s+([\d.]+)%", text)
    positions = np.array([float(p) / 100 for _, p in stops])
    colors = np.array([parse_color(c) for c, _ in stops])
    colors[:, :3] *= colors[:, 3:4]  # CSS interpolates in premultiplied space
    return positions, colors


def gradient_layer(spec, w, h):
    """Render one CSS linear-gradient(...) or radial-gradient(circle at X% Y%, ...)."""
    ys, xs = np.mgrid[0:h, 0:w] + 0.5
    kind, body = re.match(r"(linear|radial)-gradient\((.*)\)$", spec.strip()).groups()
    if kind == "linear":
        angle, stops = body.split(",", 1)
        theta = np.radians(float(angle.replace("deg", "")))
        dx, dy = np.sin(theta), -np.cos(theta)
        length = abs(w * dx) + abs(h * dy)
        t = ((xs - w / 2) * dx + (ys - h / 2) * dy) / length + 0.5
    else:
        center, stops = body.split(",", 1)
        cx, cy = (float(v) / 100 for v in re.findall(r"([\d.]+)%", center))
        cx, cy = cx * w, cy * h
        radius = max(np.hypot(px - cx, py - cy) for px in (0, w) for py in (0, h))
        t = np.hypot(xs - cx, ys - cy) / radius
    positions, colors = parse_stops(stops)
    t = np.clip(t, 0, 1)
    return np.stack([np.interp(t, positions, colors[:, c]) for c in range(4)], axis=-1)


def split_layers(css):
    layers, depth, start = [], 0, 0
    for i, ch in enumerate(css):
        depth += ch == "("
        depth -= ch == ")"
        if ch == "," and depth == 0:
            layers.append(css[start:i])
            start = i + 1
    layers.append(css[start:])
    return [layer.strip() for layer in layers]


def render_css(css, w, h):
    """Composite CSS background layers (first on top) into premultiplied RGBA."""
    out = np.zeros((h, w, 4))
    for layer in reversed(split_layers(css)):
        top = gradient_layer(layer, w, h)
        out = top + out * (1 - top[..., 3:4])
    return out


def to_image(premultiplied):
    rgb = premultiplied[..., :3] / np.maximum(premultiplied[..., 3:4], 1e-6)
    rgb = np.clip(rgb * 255, 0, 255).round().astype(np.uint8)
    return Image.fromarray(rgb, "RGB")


def draw_polygon(canvas, points, color=None, gradient=None):
    """Paint an antialiased polygon (absolute px) onto a premultiplied canvas.

    The paint is a straight RGBA colour, or a premultiplied gradient canvas.
    """
    h, w = canvas.shape[:2]
    mask = Image.new("L", (w * 2, h * 2), 0)
    ImageDraw.Draw(mask).polygon([(x * 2, y * 2) for x, y in points], fill=255)
    a = np.asarray(mask.resize((w, h), Image.LANCZOS), float)[..., None] / 255
    if gradient is None:
        r, g, b, alpha = color
        gradient = np.broadcast_to(np.array([r * alpha, g * alpha, b * alpha, alpha]), canvas.shape)
    return gradient * a + canvas * (1 - gradient[..., 3:4] * a)


def clip_points(left, top, width, height, percents):
    return [(left + width * x / 100, top + height * y / 100) for x, y in percents]


# The mockups' artwork gradients (docs/mockups/source/*.dc.html).
ART = {
    "coast": "radial-gradient(circle at 72% 56%, rgba(255,196,128,0.6) 0%, rgba(255,196,128,0) 22%), linear-gradient(180deg, #16243f 0%, #3b3a63 28%, #8c5b74 46%, #e59a63 57%, #1f3d47 60%, #0b171b 100%)",
    "desert": "radial-gradient(circle at 30% 30%, rgba(255,236,190,0.55) 0%, rgba(255,236,190,0) 30%), linear-gradient(170deg, #f4c27a 0%, #d9844f 45%, #6e3b2a 78%, #2a1510 100%)",
    "forest": "linear-gradient(180deg, #b7c4b4 0%, #6f8676 34%, #2e4637 66%, #121c16 100%)",
    "pink": "radial-gradient(circle at 65% 35%, rgba(255,220,210,0.5) 0%, rgba(255,220,210,0) 28%), linear-gradient(170deg, #ffb6a3 0%, #e86f86 45%, #5a2a5e 100%)",
    "teal": "linear-gradient(190deg, #0b3a4a 0%, #127c86 52%, #9fe0d4 100%)",
    "snow": "linear-gradient(180deg, #e3edf5 0%, #9fbbd3 42%, #3a5672 78%, #1a2738 100%)",
    "noir": "radial-gradient(circle at 70% 25%, rgba(255,80,60,0.45) 0%, rgba(255,80,60,0) 35%), linear-gradient(135deg, #0b0b0b 0%, #2a0a0a 50%, #8f1a1a 100%)",
    "golden": "linear-gradient(175deg, #ffd58a 0%, #f0a04b 34%, #6b5b2e 70%, #2b2414 100%)",
    "jungle": "linear-gradient(185deg, #c9e27b 0%, #4f8f3a 45%, #143a22 100%)",
    "concrete": "linear-gradient(160deg, #b4b9be 0%, #6b7177 50%, #24282c 100%)",
    "mist": "linear-gradient(180deg, #8fa3a8 0%, #4e6468 45%, #1c2a2d 100%)",
    "space": "radial-gradient(circle at 32% 28%, #8c6cf0 0%, #3a2a80 30%, #120c2c 70%, #07060f 100%)",
    "dune": "linear-gradient(160deg, #e9b98a 0%, #b9764c 50%, #4a2618 100%)",
    "neon": "linear-gradient(200deg, #12081f 0%, #3b1260 40%, #d43f8d 72%, #ffb36b 100%)",
    "sea": "linear-gradient(175deg, #a8e6e0 0%, #2f9aa8 45%, #0d3b4f 100%)",
    "coral": "linear-gradient(165deg, #ffcf9e 0%, #ff8a65 45%, #8a2f3c 100%)",
}
HERO_COAST = "radial-gradient(circle at 74% 57%, rgba(255,200,140,0.6) 0%, rgba(255,170,110,0.18) 11%, rgba(255,170,110,0) 24%), linear-gradient(180deg, #16243f 0%, #3b3a63 27%, #8c5b74 45%, #e59a63 56.5%, #f6c07f 59.5%, #1f3d47 60%, #142c33 72%, #0b171b 100%)"
CARDS = ["coast", "desert", "forest", "pink", "teal"]
POSTERS = ["snow", "noir", "golden", "jungle", "concrete", "mist", "space", "dune", "neon", "sea", "coral"]


def hero_coast():
    """The lighthouse scene of mockup 01 (Main.dc.html), 1400x820."""
    w, h = 1400, 820
    canvas = render_css(HERO_COAST, w, h)
    dark = parse_color("#0b1418")
    canvas = draw_polygon(canvas, clip_points(860, 468, 600, 220, [(0, 100), (7, 58), (20, 40), (38, 31), (58, 27),
                                                                    (78, 21), (100, 18), (100, 100)]), dark)
    canvas = draw_polygon(canvas, clip_points(1150, 300, 44, 240, [(30, 0), (70, 0), (100, 100), (0, 100)]), dark)
    beam = np.zeros_like(canvas)
    beam[236:364, 620:1180] = render_css(
        "linear-gradient(270deg, rgba(255,230,184,0.34) 0%, rgba(255,230,184,0) 100%)", 560, 128)
    canvas = draw_polygon(canvas, clip_points(620, 236, 560, 128, [(0, 0), (100, 44), (100, 58), (0, 100)]),
                          None, gradient=beam)
    # Lamp with its glow (box-shadow 0 0 40px 16px rgba(255,214,150,.55)).
    glow = Image.new("L", (w, h), 0)
    ImageDraw.Draw(glow).rounded_rectangle([1159 - 16, 284 - 16, 1185 + 16, 304 + 16], radius=22, fill=255)
    glow = np.asarray(glow.filter(ImageFilter.GaussianBlur(20)), float)[..., None] / 255 * 0.55
    color = np.array(parse_color("rgba(255,214,150,1)")[:3])
    canvas = np.concatenate([color * glow, glow], -1) + canvas * (1 - glow)
    lamp = Image.new("L", (w, h), 0)
    ImageDraw.Draw(lamp).rounded_rectangle([1159, 284, 1185, 304], radius=6, fill=255)
    a = np.asarray(lamp, float)[..., None] / 255
    canvas = np.concatenate([np.array(parse_color("#ffe6b8")[:3]) * a, a], -1) + canvas * (1 - a)
    return to_image(canvas)


def build_placeholders():
    folder = MEDIA / "placeholder"
    folder.mkdir(parents=True, exist_ok=True)
    for name in CARDS:
        to_image(render_css(ART[name], 352, 198)).save(folder / f"card-{name}.jpg", quality=92)
    for name in CARDS + POSTERS:
        to_image(render_css(ART[name], 700, 410)).save(folder / f"hero-{name}.jpg", quality=88)
    hero_coast().save(folder / "hero-coast.jpg", quality=90)  # the full scene replaces the plain one
    for name in POSTERS:
        to_image(render_css(ART[name], 150, 225)).save(folder / f"poster-{name}.jpg", quality=92)
    print("placeholders written to", folder)


def main():
    steps = sys.argv[1:] or ["fonts", "textures", "placeholders"]
    for step in steps:
        {"fonts": build_fonts, "textures": build_textures, "placeholders": build_placeholders}[step]()


if __name__ == "__main__":
    main()
