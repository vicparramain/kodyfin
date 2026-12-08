"""Vesper's brand pictures, drawn from the board that designs them (docs/redesign/Marca.dc.html).

    python -I native/tools/brand.py              write them into the app's resources
    python -I native/tools/brand.py --check      say whether the committed ones are what this draws (exit 1 if not)
    python -I native/tools/brand.py --preview    also previews in native/captures/brand/ (git ignores captures/)

The board draws each piece in its own pixels, which are the TV's (1920x1080, xhdpi: two device pixels a dp).
Everything here follows its CSS: the gradients (premultiplied, sRGB, as a browser interpolates them), the blurs
(a box-shadow's or drop-shadow's blur is a Gaussian of half its length), the text set in Instrument Serif from the
app's own font file with its kerning (GPOS) and the board's letter-spacing, on the baseline CSS gives a line box of
line-height 1. Edges are drawn 8 times finer and averaged; colours get an ordered dither of half a level, so the
long gradients never band on the TV.

What it writes into native/app/src/main/res:

- drawable-xhdpi/banner.png (320x180: the board's banner at its own size, the Streamer's density), and -xxhdpi,
  -xxxhdpi. Square cornered: Google TV rounds, lifts, scales and brightens a banner itself (the board's second
  banner shows that focus), and Inicio's apps row rounds it as the board's tiles.
- mipmap-<mdpi..xxxhdpi>/ic_launcher_background.png and ic_launcher_foreground.png: the board's 300 px icon split
  into an adaptive icon's two layers, its square on the layers' 72 dp viewport (108 dp a layer, 450 board pixels):
  the gradient, the horizon's glow and the sheen behind; the V with its gradient and shadow and the evening star with
  its glow in front. Inside the 66 dp safe circle, so any mask keeps them whole. The board's inner top line follows
  its own rounded square, which a device's mask may not: left out.
- drawable/ic_launcher_monochrome.xml: the V and the star as outlines (Android 13's themed icons).
- drawable/splash_mark.xml: the V (its gradient, from the font's outline) and the star with its glow, for Android's
  splash screen on Noche: the layer's geometry, so the splash's visible circle (192 of its 288 dp) is the icon's
  square. The V's shadow is left out: rgba(10,8,30,.5) on Noche (12,16,40) is lost to the eye.

Needs Pillow, numpy and fontTools.
"""

import argparse
import io
import math
import pathlib
import sys

import numpy as np
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont
from PIL import Image, ImageDraw, ImageFont

NATIVE = pathlib.Path(__file__).resolve().parent.parent
RES = NATIVE / "app" / "src" / "main" / "res"
SERIF = RES / "font" / "instrument_serif.ttf"
PREVIEWS = NATIVE / "captures" / "brand"

# The brand's colours (the board: "Colores de la marca (no son los acentos)"): Noche, Índigo, Malva, Horizonte;
# the evening star and its glow, and the warm light low on the horizon
NIGHT = (0x0C, 0x10, 0x28)
INDIGO = (0x26, 0x21, 0x4F)
MAUVE = (0x6A, 0x3F, 0x78)
HORIZON = (0xE0, 0x8C, 0x58)
STAR = (0xFF, 0xE3, 0xB0)
STAR_GLOW = (255, 214, 150)
HORIZON_GLOW = (255, 196, 120)
WHITE = (255, 255, 255)
SHADOW = (10, 8, 30)

SS = 8  # edges drawn this much finer, then averaged

# Pixels per dp at each density; the banner and the icon's layers at the densities a TV may use
DENSITIES = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}
BANNER_DENSITIES = ("xhdpi", "xxhdpi", "xxxhdpi")

# The icon's square (300 board px) in an adaptive layer of 108 dp, its 72 dp viewport: 450 board px a layer
ICON = 300
LAYER = 450
INSET = (LAYER - ICON) / 2


def rgba(color, alpha=1.0):
    return (color[0] / 255, color[1] / 255, color[2] / 255, alpha)


class Canvas:
    """Premultiplied RGBA floats at the picture's pixels; drawing is given in the design's pixels, moved by
    `origin` (where the design's (0, 0) lies, in design pixels) and scaled by `scale` (pixels a design pixel)."""

    def __init__(self, width, height, scale, origin=(0.0, 0.0)):
        self.width, self.height, self.scale, self.origin = width, height, scale, origin
        self.pixels = np.zeros((height, width, 4), np.float64)
        # Each pixel's centre in the design's pixels
        xs = (np.arange(width) + 0.5) / scale - origin[0]
        ys = (np.arange(height) + 0.5) / scale - origin[1]
        self.x, self.y = np.meshgrid(xs, ys)

    def over(self, color, alpha):
        """`color` (RGB floats, or an array of them) at `alpha` (an array) over what is drawn."""
        color = np.asarray(color, np.float64)
        src = np.empty_like(self.pixels)
        src[..., 3] = alpha
        src[..., :3] = color[..., :3] * alpha[..., None] if color.ndim > 1 else np.multiply.outer(alpha, color[:3])
        self.pixels = src + self.pixels * (1 - alpha[..., None])

    def over_premultiplied(self, layer):
        self.pixels = layer + self.pixels * (1 - layer[..., 3:4])

    def inside(self, box):
        x, y, w, h = box
        return ((self.x >= x) & (self.x < x + w) & (self.y >= y) & (self.y < y + h)).astype(np.float64)

    def linear(self, box, angle, stops, clip=True):
        """CSS linear-gradient(angle, stops) over `box` (x, y, w, h): its line through the box's centre, as long
        as the box's projection on it; clamped past its ends. Painted over the box, or the whole canvas."""
        x, y, w, h = box
        rad = math.radians(angle)
        dx, dy = math.sin(rad), -math.cos(rad)
        length = abs(w * dx) + abs(h * dy)
        t = ((self.x - (x + w / 2)) * dx + (self.y - (y + h / 2)) * dy) / length + 0.5
        layer = gradient(t, stops)
        if clip:
            layer *= self.inside(box)[..., None]
        self.over_premultiplied(layer)

    def radial(self, box, centre, radii, stops):
        """CSS radial-gradient(rx ry at cx cy, stops) painted over `box`."""
        t = np.sqrt(((self.x - centre[0]) / radii[0]) ** 2 + ((self.y - centre[1]) / radii[1]) ** 2)
        self.over_premultiplied(gradient(t, stops) * self.inside(box)[..., None])

    def coverage(self, draw):
        """A shape's coverage of each pixel: `draw(image, to_pixels)` paints it white on an L image SS times
        finer, given the function that takes design pixels to that image's."""
        big = Image.new("L", (self.width * SS, self.height * SS), 0)
        factor = self.scale * SS

        def to_pixels(x, y):
            return (x + self.origin[0]) * factor, (y + self.origin[1]) * factor

        draw(big, to_pixels, factor)
        small = big.resize((self.width, self.height), Image.BOX)
        return np.asarray(small, np.float64) / 255

    def circle(self, cx, cy, r):
        def draw(image, to_pixels, factor):
            x, y = to_pixels(cx, cy)
            ImageDraw.Draw(image).ellipse([x - r * factor, y - r * factor, x + r * factor, y + r * factor], fill=255)

        # A circle's own coverage, exact enough at SS: PIL's ellipse covers whole fine pixels
        return self.coverage(draw)

    def blur(self, mask, sigma, dx=0.0, dy=0.0):
        """A Gaussian blur of `mask` (sigma in design pixels), moved by (dx, dy): CSS's blur of a shadow."""
        return gaussian(self.height, sigma * self.scale, dy * self.scale) @ mask @ \
            gaussian(self.width, sigma * self.scale, dx * self.scale).T


def gradient(t, stops):
    """Premultiplied RGBA along `t` (an array) through CSS colour stops [(offset, (r, g, b, a))]."""
    offsets = np.array([s[0] for s in stops])
    colours = np.array([[c[0] * c[3], c[1] * c[3], c[2] * c[3], c[3]] for _, c in stops])
    t = np.clip(t, offsets[0], offsets[-1])
    out = np.empty(t.shape + (4,))
    for channel in range(4):
        out[..., channel] = np.interp(t, offsets, colours[:, channel])
    return out


def gaussian(n, sigma, shift):
    """The matrix that blurs a line of n pixels with a Gaussian of `sigma` pixels and moves it by `shift`:
    what falls past the ends is lost, as past a picture's edge nothing is drawn."""
    i = np.arange(n)[:, None] - shift
    j = np.arange(n)[None, :]
    if sigma < 1e-6:
        return (np.abs(i - j) < 0.5).astype(np.float64)
    weights = np.exp(-((i - j) ** 2) / (2 * sigma * sigma))
    return weights / (sigma * math.sqrt(2 * math.pi))


def box_shadow_glow(canvas, cx, cy, radius, blur, spread, color, alpha):
    """A round element's box-shadow 0 0 blur spread: its disc grown by the spread, blurred (sigma blur / 2)."""
    disc = canvas.circle(cx, cy, radius + spread)
    canvas.over(rgba(color), canvas.blur(disc, blur / 2) * alpha)


class Serif:
    """Instrument Serif from the app's font: advances and GPOS kerning (as a browser sets the text) and outlines."""

    def __init__(self):
        self.font = TTFont(SERIF)
        self.units = self.font["head"].unitsPerEm
        self.cmap = self.font.getBestCmap()
        self.ascent = self.font["hhea"].ascent / self.units
        self.descent = -self.font["hhea"].descent / self.units
        self.glyphs = self.font.getGlyphSet()

    def glyph(self, char):
        return self.cmap[ord(char)]

    def advance(self, char):
        return self.font["hmtx"][self.glyph(char)][0] / self.units

    def kern(self, left, right):
        """The pair's kerning from GPOS's pair adjustments, in em (Instrument Serif keeps it there only)."""
        a, b = self.glyph(left), self.glyph(right)
        for lookup in self.font["GPOS"].table.LookupList.Lookup:
            for table in lookup.SubTable:
                if lookup.LookupType == 9:
                    table = table.ExtSubTable
                if table.LookupType != 2 or a not in table.Coverage.glyphs:
                    continue
                if table.Format == 1:
                    for pair in table.PairSet[table.Coverage.glyphs.index(a)].PairValueRecord:
                        if pair.SecondGlyph == b and pair.Value1 is not None:
                            return getattr(pair.Value1, "XAdvance", 0) / self.units
                else:
                    first = table.ClassDef1.classDefs.get(a, 0)
                    second = table.ClassDef2.classDefs.get(b, 0)
                    value = table.Class1Record[first].Class2Record[second].Value1
                    if value is not None and getattr(value, "XAdvance", 0):
                        return value.XAdvance / self.units
        return 0.0

    def layout(self, text, size, left, top, tracking=0.0, width=None):
        """Each character's pen position and the baseline, in design pixels, for a line box of line-height 1 at
        (left, top): CSS halves the line's leading above and below the font's ascent and descent. `width` centres
        the line in it (text-align: center); `tracking` is the letter-spacing in em, after every character."""
        pens, x = [], 0.0
        for i, char in enumerate(text):
            pens.append(x)
            x += self.advance(char) * size + tracking * size
            if i + 1 < len(text):
                x += self.kern(char, text[i + 1]) * size
        start = left + ((width - x) / 2 if width is not None else 0)
        baseline = top + (size - (self.ascent + self.descent) * size) / 2 + self.ascent * size
        return [start + p for p in pens], baseline

    def mask(self, canvas, text, size, left, top, tracking=0.0, width=None):
        pens, baseline = self.layout(text, size, left, top, tracking, width)

        def draw(image, to_pixels, factor):
            face = ImageFont.truetype(str(SERIF), max(1, round(size * factor)))
            ink = ImageDraw.Draw(image)
            for char, pen in zip(text, pens):
                ink.text(to_pixels(pen, baseline), char, font=face, fill=255, anchor="ls")

        return canvas.coverage(draw)

    def outline(self, text, size, left, top, tracking=0.0, width=None, offset=(0.0, 0.0)):
        """The text as SVG path data in design pixels (moved by `offset`), for a vector drawable: outlined."""
        pens, baseline = self.layout(text, size, left, top, tracking, width)
        scale = size / self.units
        data = []
        for char, pen in zip(text, pens):
            svg = SVGPathPen(self.glyphs, ntos=lambda v: ("%.2f" % v).rstrip("0").rstrip("."))
            transform = (scale, 0, 0, -scale, pen + offset[0], baseline + offset[1])
            self.glyphs[self.glyph(char)].draw(TransformPen(svg, transform))
            data.append(svg.getCommands())
        return " ".join(data)


# --- The board's pieces (Marca.dc.html), each in its own design pixels ---

BANNER_W, BANNER_H = 320, 180


def banner(serif, scale):
    """The board's banner: 320x180, its gradient, the horizon's glow, "Vesper" at 84 px from (44, 46) with
    letter-spacing -.01em, the star (10 px at 276, 52) with its glow, and the sheen from the top left."""
    canvas = Canvas(round(BANNER_W * scale), round(BANNER_H * scale), scale)
    box = (0, 0, BANNER_W, BANNER_H)
    canvas.linear(box, 180, [(0, rgba(NIGHT)), (.46, rgba(INDIGO)), (.78, rgba(MAUVE)), (1, rgba(HORIZON))])
    canvas.radial((0, 90, 320, 90), (160, 180), (0.7 * 320, 90),
                  [(0, rgba(HORIZON_GLOW, .55)), (1, rgba(HORIZON_GLOW, 0))])
    canvas.over(rgba(WHITE), serif.mask(canvas, "Vesper", 84, 44, 46, tracking=-0.01))
    box_shadow_glow(canvas, 281, 57, 5, 10, 2, STAR_GLOW, .8)
    canvas.over(rgba(STAR), canvas.circle(281, 57, 5))
    canvas.linear(box, 135, [(0, rgba(WHITE, .18)), (.40, rgba(WHITE, 0))])
    return canvas


# The icon's V: a 300 px line box of 236 px Instrument Serif from y 34, centred; its fill white to .72 white
# from 10 % to 90 % of that box, its drop-shadow 0 8px 18px rgba(10,8,30,.5); the star, 18 px at (204, 66)
V_SIZE, V_TOP = 236, 34
V_FILL = [(.10, rgba(WHITE, 1)), (.90, rgba(WHITE, .72))]
STAR_CX, STAR_CY, STAR_R = 213, 75, 9


def icon_back(scale, size):
    """The icon's back layer: its gradient, the horizon's glow and the sheen, past its square into the layer."""
    canvas = Canvas(size, size, scale, origin=(INSET, INSET))
    square = (0, 0, ICON, ICON)
    canvas.linear(square, 180, [(0, rgba(NIGHT)), (.48, rgba(INDIGO)), (.78, rgba(MAUVE)), (1, rgba(HORIZON))],
                  clip=False)
    canvas.radial((-INSET, 170, LAYER, 130 + INSET), (150, 300), (0.7 * ICON, 130),
                  [(0, rgba(HORIZON_GLOW, .6)), (1, rgba(HORIZON_GLOW, 0))])
    canvas.linear(square, 135, [(0, rgba(WHITE, .22)), (.42, rgba(WHITE, 0))], clip=False)
    return canvas


def icon_front(serif, scale, size, origin=(INSET, INSET)):
    """The icon's front layer: the V over its shadow, the star over its glow, on nothing."""
    canvas = Canvas(size, size, scale, origin=origin)
    v = serif.mask(canvas, "V", V_SIZE, 0, V_TOP, width=ICON)
    fill = gradient((canvas.y - V_TOP) / V_SIZE, V_FILL)
    # The element's alpha is the fill's within the V: its shadow takes that, blurred
    alpha = v * fill[..., 3]
    canvas.over(rgba(SHADOW), canvas.blur(alpha, 9, 0, 8) * .5)
    canvas.over_premultiplied(fill * v[..., None])
    box_shadow_glow(canvas, STAR_CX, STAR_CY, STAR_R, 14, 3, STAR_GLOW, .8)
    canvas.over(rgba(STAR), canvas.circle(STAR_CX, STAR_CY, STAR_R))
    return canvas


def icon_board(serif, scale):
    """The board's icon whole, for the previews: its square (to be rounded at 68) with the inner top line
    (inset 0 1px 0 rgba(255,255,255,.3)) under its children, and the sheen over the V and the star."""
    size = round(ICON * scale)
    canvas = Canvas(size, size, scale)
    square = (0, 0, ICON, ICON)
    canvas.linear(square, 180, [(0, rgba(NIGHT)), (.48, rgba(INDIGO)), (.78, rgba(MAUVE)), (1, rgba(HORIZON))])
    whole = np.asarray(rounded_mask((size, size), 68 * scale), np.float64) / 255
    lower = np.zeros_like(whole)
    step = max(1, round(scale))
    lower[step:] = whole[:-step]
    canvas.over(rgba(WHITE), whole * (1 - lower) * .3)
    canvas.radial((0, 170, 300, 130), (150, 300), (0.7 * ICON, 130),
                  [(0, rgba(HORIZON_GLOW, .6)), (1, rgba(HORIZON_GLOW, 0))])
    canvas.over_premultiplied(icon_front(serif, scale, size, origin=(0, 0)).pixels)
    canvas.linear(square, 135, [(0, rgba(WHITE, .22)), (.42, rgba(WHITE, 0))])
    return canvas


# --- Vectors: the V and the star as outlines ---

def splash_vector(serif):
    """Android's splash icon: the layer's geometry at 288 dp, the V with its fill, the star with its glow drawn as
    a radial gradient through the blurred disc's own profile."""
    v = serif.outline("V", V_SIZE, 0, V_TOP, width=ICON, offset=(INSET, INSET))
    top = V_TOP + INSET
    start, end = top + V_FILL[0][0] * V_SIZE, top + V_FILL[1][0] * V_SIZE
    cx, cy = STAR_CX + INSET, STAR_CY + INSET
    reach = STAR_R + 3 + 3 * 7
    stops = glow_profile(STAR_R + 3, 7, reach, .8)
    items = "\n".join(
        '                    <item android:offset="%.3f" android:color="%s" />' % (offset, argb(STAR_GLOW, alpha))
        for offset, alpha in stops)
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- Vesper's splash mark (native/tools/brand.py, from docs/redesign/Marca.dc.html's icon): the V in Instrument
     Serif, outlined, white to .72 white, and the evening star with its glow, on the splash's Noche. The icon's
     450 px adaptive layer on 288 dp: the splash shows its middle 192 dp, the icon's square. -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:aapt="http://schemas.android.com/aapt"
    android:width="288dp"
    android:height="288dp"
    android:viewportWidth="{LAYER}"
    android:viewportHeight="{LAYER}">
    <path android:pathData="{v}">
        <aapt:attr name="android:fillColor">
            <gradient
                android:type="linear"
                android:startX="0"
                android:startY="{start:.2f}"
                android:endX="0"
                android:endY="{end:.2f}"
                android:startColor="{argb(WHITE, 1)}"
                android:endColor="{argb(WHITE, .72)}"
                android:tileMode="clamp" />
        </aapt:attr>
    </path>
    <path android:pathData="{circle_path(cx, cy, reach)}">
        <aapt:attr name="android:fillColor">
            <gradient
                android:type="radial"
                android:centerX="{cx}"
                android:centerY="{cy}"
                android:gradientRadius="{reach}">
{items}
            </gradient>
        </aapt:attr>
    </path>
    <path
        android:fillColor="{argb(STAR, 1)}"
        android:pathData="{circle_path(cx, cy, STAR_R)}" />
</vector>
"""


def monochrome_vector(serif):
    v = serif.outline("V", V_SIZE, 0, V_TOP, width=ICON, offset=(INSET, INSET))
    return f"""<?xml version="1.0" encoding="utf-8"?>
<!-- The icon's monochrome layer for Android 13's themed icons (native/tools/brand.py): the V and the star -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="{LAYER}"
    android:viewportHeight="{LAYER}">
    <path
        android:fillColor="#FFFFFFFF"
        android:pathData="{v}" />
    <path
        android:fillColor="#FFFFFFFF"
        android:pathData="{circle_path(STAR_CX + INSET, STAR_CY + INSET, STAR_R)}" />
</vector>
"""


def circle_path(cx, cy, r):
    return f"M{cx - r},{cy}a{r},{r} 0 1,0 {2 * r},0a{r},{r} 0 1,0 -{2 * r},0Z"


def argb(color, alpha):
    return "#%02X%02X%02X%02X" % (round(alpha * 255), *color)


def glow_profile(radius, sigma, reach, alpha, count=13):
    """A disc of `radius` blurred by `sigma`, along a radius to `reach`: (offset, alpha) stops of the radial
    gradient that draws it, the 2D blur worked out numerically."""
    grid = np.linspace(-reach - 4 * sigma, reach + 4 * sigma, 801)
    step = grid[1] - grid[0]
    xx, yy = np.meshgrid(grid, grid)
    disc = (xx * xx + yy * yy <= radius * radius).astype(np.float64)
    kernel = np.exp(-(grid ** 2) / (2 * sigma * sigma))
    kernel /= kernel.sum()
    blurred = np.apply_along_axis(lambda r: np.convolve(r, kernel, "same"), 1, disc)
    blurred = np.apply_along_axis(lambda c: np.convolve(c, kernel, "same"), 0, blurred)
    middle = len(grid) // 2
    stops = []
    for offset in np.linspace(0, 1, count):
        index = middle + int(round(offset * reach / step))
        stops.append((offset, float(blurred[middle, index]) * alpha))
    stops[-1] = (1.0, 0.0)
    return stops


# --- Pictures out ---

BAYER = np.array([[0, 8, 2, 10], [12, 4, 14, 6], [3, 11, 1, 9], [15, 7, 13, 5]], np.float64) / 16 + 1 / 32


def picture(canvas, opaque):
    """8-bit RGBA (or RGB) from the premultiplied floats: unpremultiplied, with an ordered dither of half a level."""
    pixels = canvas.pixels
    alpha = np.clip(pixels[..., 3], 0, 1)
    colour = np.where(alpha[..., None] > 1e-6, pixels[..., :3] / np.maximum(alpha[..., None], 1e-6), 0)
    h, w = alpha.shape
    threshold = np.tile(BAYER, (h // 4 + 1, w // 4 + 1))[:h, :w]
    quantised = np.floor(np.clip(colour, 0, 1) * 255 + threshold[..., None]).clip(0, 255).astype(np.uint8)
    if opaque:
        return Image.fromarray(quantised, "RGB")
    a = np.floor(alpha * 255 + threshold).clip(0, 255).astype(np.uint8)
    return Image.fromarray(np.dstack([quantised, a]), "RGBA")


def outputs(serif):
    """Every file this draws: its path under res/ and its bytes."""
    files = {}
    for name in BANNER_DENSITIES:
        files["drawable-%s/banner.png" % name] = png(picture(banner(serif, DENSITIES[name] / 2), opaque=True))
    for name, factor in DENSITIES.items():
        size = round(108 * factor)
        scale = size / LAYER
        files["mipmap-%s/ic_launcher_background.png" % name] = png(picture(icon_back(scale, size), opaque=True))
        files["mipmap-%s/ic_launcher_foreground.png" % name] = png(picture(icon_front(serif, scale, size), opaque=False))
    files["drawable/splash_mark.xml"] = splash_vector(serif).encode("utf-8")
    files["drawable/ic_launcher_monochrome.xml"] = monochrome_vector(serif).encode("utf-8")
    return files


def png(image):
    out = io.BytesIO()
    image.save(out, "PNG", optimize=True)
    return out.getvalue()


def previews(serif):
    """The board's pieces as it draws them, at 4x: the banner in its 22 px corners, the icon in its square."""
    PREVIEWS.mkdir(parents=True, exist_ok=True)
    scale = 4
    banner_canvas = banner(serif, scale)
    image = picture(banner_canvas, opaque=True).convert("RGBA")
    image.putalpha(rounded_mask(image.size, 22 * scale))
    image.save(PREVIEWS / "banner-4x.png")
    picture(banner(serif, 1), opaque=True).save(PREVIEWS / "banner-1x.png")
    board_icon = picture(icon_board(serif, scale), opaque=True).convert("RGBA")
    board_icon.putalpha(rounded_mask(board_icon.size, 68 * scale))
    board_icon.save(PREVIEWS / "icon-4x.png")
    picture(icon_board(serif, 1), opaque=True).save(PREVIEWS / "icon-1x.png")
    print("previews in", PREVIEWS)


def same_file(on_disk, drawn, relative):
    """Whether a file on disk is what this draws: a vector's text as git may have checked it out (CRLF on Windows)."""
    if relative.endswith(".xml"):
        return on_disk.replace(b"\r\n", b"\n") == drawn
    return on_disk == drawn


def rounded_mask(size, radius):
    big = Image.new("L", (size[0] * 4, size[1] * 4), 0)
    ImageDraw.Draw(big).rounded_rectangle([0, 0, size[0] * 4 - 1, size[1] * 4 - 1], radius * 4, fill=255)
    return big.resize(size, Image.BOX)


def main():
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("--check", action="store_true", help="compare with the committed files, write nothing")
    parser.add_argument("--preview", action="store_true", help="also draw previews in native/captures/brand")
    args = parser.parse_args()
    serif = Serif()
    files = outputs(serif)
    stale = []
    for relative, data in files.items():
        path = RES / relative
        same = path.exists() and same_file(path.read_bytes(), data, relative)
        if args.check:
            if not same:
                stale.append(relative)
            continue
        path.parent.mkdir(parents=True, exist_ok=True)
        if not same:
            path.write_bytes(data)
            print("wrote", relative)
    if args.preview:
        previews(serif)
    if args.check:
        if stale:
            print("not what brand.py draws:", ", ".join(stale))
            return 1
        print("all %d brand files are what brand.py draws" % len(files))
    return 0


if __name__ == "__main__":
    sys.exit(main())
