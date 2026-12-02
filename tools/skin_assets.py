"""Build the TV skin's fonts and textures from the mockups' values.

Usage: python tools/skin_assets.py [fonts] [textures] [fallbacks] [metrics] [person] [grid] ... [themes] [splash] [light]
       (all by default, in order)

fonts         static instances of the variable Google Fonts (OFL) the skin
              bundles, since Kodi cannot pick axes of a variable font
textures      masks, 9-slice shapes, focus rings, shadows, scrims, icons and the top
              bar's pills, drawn from the mockups' CSS and SVG (Kodi renders neither)
bar           the top bar's pills alone (also part of textures)
fallbacks     the twelve tones shown where the server has no art
metrics       advance widths of the fonts the plugin sizes buttons for, written
              to script.module.kodyfin (Kodi lists cannot size items to their text)
rows          1080i/Rows.xml: the hero's value for every row and Inicio's rows,
              as Kodi takes no container id from a property
player        the OSD's textures (media/osd): icons, pills, knob, bands
search        Buscar's mic icons and glow (also part of textures)
person        the person page's photo mask, filter pills and glow
mylist        Mi lista's hearts (page button, item menu, the empty list's), a full row's round
              buttons and the empty list's glow
sources       the marks of where a title is (Mi lista para todo, L31 and L32): Kodyfin's K., and the
              mask and edge of the services' logos, TMDb's (media/sources, masks/logo.png)
settings      Ajustes and Kodi's settings windows (media/settings): section and tile icons,
              rows, switches, slider, the context menu's panel and the glow
tmdb          TMDb's logo for the Acerca de dialog, rendered once from its SVG by a
              headless Edge or Chrome (only when asked for: python tools/skin_assets.py tmdb)
grid          the library grid's pills, letters and scrollbar (media/grid)
skips         Saltar intro, Ver la intro and the next-episode card: their buttons, the card's
              picture mask and its countdown line (media/osd)
setup         the setup wizard (mockups 88 to 92, media/setup): its steps' circles and check, the
              icons of its buttons and of what to have at hand, and script.kodyfin.setup's icon
rating        No me gusta, Me gusta and Me encanta: the end panel's buttons (media/osd) and its
              scrim, Valorar's page and round buttons and the three it opens (media/buttons)
ai            the AI's sparkle (mockups 100 to 104): Elegidas para ti's note, the pick's reason,
              Buscar's key, Preguntar and Pregúntale a la IA
recap         the sparkle on Ponme al día's page button and item-menu icon, the offer at playback
              and ¿Qué me he perdido?'s OSD pill (mockups 115 to 118)
notifications the toast's icons for Kodi's info, warning and error (media/DefaultIcon*.png) and
              the mask that rounds an add-on's icon (DialogNotification.xml)
apps          Inicio's Aplicaciones (boards L21 to L28): the tile's mask and surface, the Play Store's
              own tile, ÚLTIMA's mark and Mover's arrows (media/apps); the control centre's (L29,
              L30): the clock's pill and the panel's icons (media/bar, media/control)
weather       the weather's eleven icons (board L37, Lucide's) at each size they show: 26 px beside
              the clock, 28 and 56 in the control centre (media/weather, kodyfin.weather)
themes        the colour themes (colors/*.xml: a mode and an accent each) and the boards' palette,
              from kodyfin.palette
splash        Kodi's start-up picture, one per mode and accent (media/splash, mockups 133 to 135),
              and the two textures of the cover that hands it over to Inicio
light        Claro's copies of the textures whose colours are baked in (media/light/), after
              the others: recoloured from them

Everything is written into addons/skin.kodyfin.tv. Run it again after
changing a value here; the output is deterministic.
"""

import math
import re
import sys
import urllib.parse
import urllib.request
from collections import namedtuple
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
# The fades of artwork into the page: white, tinted by the skin with the page's colour in each mode
FADE = (255, 255, 255)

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


def soft_disc(box, diameter, soft, gamma, ss=32):
    """A disc of `diameter` px centred in a `box` px square, its edge blurred by `soft` px (a
    Gaussian's sigma) and its coverage raised to `gamma`; and one column of a bar as tall, with the
    same edge (L masks)."""
    size = box * ss
    lo, hi = round((box - diameter) / 2 * ss), round((box + diameter) / 2 * ss)
    masks = []
    for bar in (False, True):
        mask = Image.new("L", (size, size), 0)
        if bar:
            ImageDraw.Draw(mask).rectangle([0, lo, size - 1, hi - 1], fill=255)
        else:
            ImageDraw.Draw(mask).ellipse([lo, lo, hi - 1, hi - 1], fill=255)
        mask = mask.filter(ImageFilter.GaussianBlur(soft * ss)).resize((box, box), Image.BOX)
        coverage = (np.asarray(mask, float) / 255) ** gamma
        masks.append(Image.fromarray((coverage * 255).round().astype(np.uint8), "L"))
    return masks[0], masks[1].crop((box // 2, 0, box // 2 + 1, box))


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
        elif kind == "arc":
            # Angles in degrees, clockwise from three o'clock, drawn clockwise from start to end.
            _, cx, cy, r, start, end = shape
            draw.arc([(cx - r) * scale - w / 2, (cy - r) * scale - w / 2, (cx + r) * scale + w / 2,
                      (cy + r) * scale + w / 2], start, end, fill=255, width=round(w))
            for angle in (start, end):
                dot(cx + r * math.cos(math.radians(angle)), cy + r * math.sin(math.radians(angle)))
    for polygon in fills:
        draw.polygon([(x * scale, y * scale) for x, y in polygon], fill=255)
    return white(downsample(mask, (size, size)))


# The watched mark (mockup 29), from its SVG's 32-unit box: a circle of radius 15.25 filled with
# the ground at 80 % and outlined 1.5 wide in white at 85 %, and a white check 2.6 wide, on
# posters, cards, grid cells and episodes. Season tabs draw it at 22 px with a circle of 15 and
# lines of 2 and 3.2, filled solid on the white pill of the season on show. Baked at its size, so
# Kodi never scales it.
WATCHED_SIZE, WATCHED_TAB_SIZE = 32, 22
WATCHED_CHECK = [(10.2, 16.4), (14.1, 20.3), (21.8, 12.0)]


def watched_badge(size, radius=15.25, line=1.5, check=2.6, fill=0.8):
    big = size * SS
    scale = big / 32.0

    def disc(r):
        mask = Image.new("L", (big, big), 0)
        ImageDraw.Draw(mask).ellipse([(16 - r) * scale, (16 - r) * scale, (16 + r) * scale - 1, (16 + r) * scale - 1],
                                     fill=255)
        return np.asarray(downsample(mask, (size, size)), np.float32) / 255

    def layer(color, alpha):
        image = Image.new("RGBA", (size, size), color + (0,))
        image.putalpha(Image.fromarray((np.clip(alpha, 0, 1) * 255).round().astype(np.uint8), "L"))
        return image

    body = layer((10, 11, 14), disc(radius) * fill)
    ring = layer((244, 245, 247), (disc(radius + line / 2) - disc(radius - line / 2)) * 0.85)
    mark = Image.new("L", (big, big), 0)
    draw = ImageDraw.Draw(mark)
    points = [(x * scale, y * scale) for x, y in WATCHED_CHECK]
    width = check * scale
    draw.line(points, fill=255, width=round(width), joint="curve")
    for x, y in points:  # round caps
        draw.ellipse([x - width / 2, y - width / 2, x + width / 2, y + width / 2], fill=255)
    ink = layer((244, 245, 247), np.asarray(downsample(mark, (size, size)), np.float32) / 255)
    return Image.alpha_composite(Image.alpha_composite(body, ring), ink)


# The places' icons (the top bar's, BarraSuperior.dc.html): Buscar, Inicio, Mi lista and Ajustes
ICONS = {
    "search": [("circle", 11, 11, 6.5), ("line", [(16, 16), (20.5, 20.5)])],
    # Inicio: the house of the first boards' rail (Main.dc.html), roof, walls and door
    "home": [("line", [(3.5, 10.5), (12, 4), (20.5, 10.5)]), ("line", [(5.5, 9.5), (5.5, 20), (18.5, 20), (18.5, 9.5)]),
             ("line", [(10, 20), (10, 14.5), (14, 14.5), (14, 20)])],
    "settings": [("line", [(4, 7), (13, 7)]), ("line", [(17, 7), (20, 7)]), ("line", [(4, 12), (7, 12)]),
                 ("line", [(11, 12), (20, 12)]), ("line", [(4, 17), (15, 17)]), ("line", [(19, 17), (20, 17)]),
                 ("circle", 15, 7, 2), ("circle", 9, 12, 2), ("circle", 17, 17, 2)],
    # Mi lista: Feather's heart, its two lobes as arcs of r 5.5 around (7.05, 8.5) and (16.95, 8.5)
    "heart": [("arc", 7.05, 8.5, 5.5, 135, 315), ("arc", 16.95, 8.5, 5.5, 225, 405),
              ("line", [(13.06, 4.61), (12, 5.67), (10.94, 4.61)]),
              ("line", [(3.16, 12.39), (12, 21.23), (20.84, 12.39)])],
    # Juegos: Lucide's gamepad-2 (boards 136 to 146), its body in lines and arcs: corners of r 4 at the top,
    # of r 3 under the grips, the notch between them; a cross and two buttons
    "gamepad": [("line", [(6.68, 5), (17.32, 5)]), ("arc", 17.32, 9, 4, 270, 355), ("line", [(21.3, 8.65), (22, 16)]),
                ("arc", 19, 16, 3, 0, 90),
                ("line", [(19, 19), (17.6, 18.5), (15.6, 16.6), (14.2, 16), (9.8, 16), (8.4, 16.6), (6.4, 18.5), (5, 19)]),
                ("arc", 5, 16, 3, 90, 180), ("line", [(2, 16), (2.7, 8.65)]), ("arc", 6.68, 9, 4, 185, 270),
                ("line", [(6, 11), (10, 11)]), ("line", [(8, 9), (8, 13)]), ("circle", 15, 12, 0.45),
                ("circle", 18, 10, 0.45)],
    # Películas: Lucide's film, a frame of film with its two rows of sprocket holes
    "film": [("rect", 3, 3, 18, 18, 2), ("line", [(7, 3), (7, 21)]), ("line", [(17, 3), (17, 21)]),
             ("line", [(3, 12), (21, 12)]), ("line", [(3, 7.5), (7, 7.5)]), ("line", [(3, 16.5), (7, 16.5)]),
             ("line", [(17, 7.5), (21, 7.5)]), ("line", [(17, 16.5), (21, 16.5)])],
    # Series: Lucide's tv, a screen with its aerial
    "tv": [("rect", 2, 7, 20, 15, 2), ("line", [(17, 2), (12, 7), (7, 2)])],
    # Anime: a torii in Lucide's lines (Lucide has none): the top beam turned up at its ends, the tie
    # beam, the two posts and the strut between the beams
    "torii": [("line", [(2.5, 4), (5, 5.5), (19, 5.5), (21.5, 4)]), ("line", [(4.5, 9.5), (19.5, 9.5)]),
              ("line", [(7, 5.5), (7, 21)]), ("line", [(17, 5.5), (17, 21)]), ("line", [(12, 5.5), (12, 9.5)])],
    # Documentales: Lucide's globe, its meridians two arcs of r 14.5 through the poles
    "globe": [("circle", 12, 12, 10), ("arc", 22.5, 12, 14.5, 136.4, 223.6), ("arc", 1.5, 12, 14.5, 316.4, 403.6),
              ("line", [(2, 12), (22, 12)])],
    # En directo: Lucide's radio, a broadcast's waves round its point (Series has the screen)
    "broadcast": [("circle", 12, 12, 2), ("arc", 12, 12, 6, 135, 225), ("arc", 12, 12, 6, 315, 405),
                  ("arc", 12, 12, 10, 135, 225), ("arc", 12, 12, 10, 315, 405)],
}
STAR = [(12, 3.2), (14.6, 8.7), (20.6, 9.4), (16.1, 13.5), (17.3, 19.4), (12, 16.5), (6.7, 19.4), (7.9, 13.5),
        (3.4, 9.4), (9.4, 8.7)]
# Buscar's mic key (mockup 05, 28 px in a 64 px key): "rect 9,3 6x11 rx 3; M5.5 11a6.5 6.5 0 0 0 13 0;
# M12 17.5V21", the arc below its centre from three o'clock to nine. The keyboard dialog's
# voice mode draws it larger (MIC_LARGE).
MIC = [("rect", 9, 3, 6, 11, 3), ("arc", 12, 11, 6.5, 0, 180), ("line", [(12, 17.5), (12, 21)])]
MIC_LARGE = 72
# Buscar's Borrar key, beside Borrar todo (28 px in a 64 px key): Lucide's delete, a key pointing left with
# an x, "M10 5h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H10l-7.7-7z; m12 9 6 6; m18 9-6 6"
BACKSPACE = [("line", [(10, 5), (20, 5)]), ("arc", 20, 7, 2, 270, 360), ("line", [(22, 7), (22, 17)]),
             ("arc", 20, 17, 2, 0, 90), ("line", [(20, 19), (10, 19), (2.6, 12), (10, 5)]),
             ("line", [(12, 9), (18, 15)]), ("line", [(18, 9), (12, 15)])]


def heart_outline(steps=24):
    """Mi lista's heart (ICONS["heart"]) as one closed shape, to fill: from the bottom point up
    the left side, round the left lobe, the notch, round the right lobe and down again."""
    def lobe(cx, start, end):
        return [(cx + 5.5 * math.cos(math.radians(angle)), 8.5 + 5.5 * math.sin(math.radians(angle)))
                for angle in np.linspace(start, end, steps)]
    return [(12, 21.23)] + lobe(7.05, 135, 315) + [(12, 5.67)] + lobe(16.95, 225, 405)


# Buttons and menus (mockups 10, 13 to 15), 24 px: (strokes, stroke width, filled polygons)
ACTION_ICONS = {
    "play": ([], 2, [[(7, 5), (7, 19), (18, 12)]]),
    # SVG "M4 4v6h6 M5.5 15a7 7 0 1 0 1.6-7.4L4 10": the arc's centre and angles worked out from it
    "restart": ([("line", [(4, 4), (4, 10), (10, 10)]), ("line", [(7.1, 7.6), (4, 10)]),
                 ("arc", 12.05, 12.54, 7, 224.9, 519.4)], 2, []),
    "trailer": ([("rect", 2.5, 5, 19, 14, 3)], 1.8, [[(10, 9.2), (10, 14.8), (14.6, 12)]]),
    "versions": ([("line", [(12, 3.5), (20.5, 7.75), (12, 12), (3.5, 7.75), (12, 3.5)]),
                  ("line", [(3.5, 12), (12, 16.25), (20.5, 12)]),
                  ("line", [(3.5, 16.25), (12, 20.5), (20.5, 16.25)])], 1.8, []),
    "seen": ([("line", [(5, 12.5), (9.5, 17), (19, 7.5)])], 2, []),
    # Ir a la serie: a screen with its aerial, the former rail's Series
    "series": ([("rect", 2.5, 7, 19, 13, 2.5), ("line", [(8, 3), (12, 7), (16, 3)])], 1.8, []),
    "remove": ([("line", [(6.5, 6.5), (17.5, 17.5)]), ("line", [(17.5, 6.5), (6.5, 17.5)])], 2, []),
    # Leer más: lines of text, the last one shorter
    "more": ([("line", [(5, 7), (19, 7)]), ("line", [(5, 12), (19, 12)]), ("line", [(5, 17), (13, 17)])], 2, []),
    # An app's menu (board L21): Abrir (the play triangle's outline), Mover (both ways along the row),
    # Quitar de Inicio (a minus: the app stays installed) and Ordenar en Ajustes (the sliders)
    "open": ([("line", [(7, 5.5), (7, 18.5), (17.5, 12), (7, 5.5)])], 1.8, []),
    "move": ([("line", [(7, 8), (3, 12), (7, 16)]), ("line", [(17, 8), (21, 12), (17, 16)]),
              ("line", [(3, 12), (21, 12)])], 1.8, []),
    "minus": ([("line", [(5, 12), (19, 12)])], 1.8, []),
    "order": ([("line", [(4, 7), (13, 7)]), ("line", [(17, 7), (20, 7)]), ("line", [(4, 12), (7, 12)]),
               ("line", [(11, 12), (20, 12)]), ("line", [(4, 17), (15, 17)]), ("line", [(19, 17), (20, 17)])],
              1.8, []),
    # Mi lista (mockup 37): the heart empty while the title is not in it, full once it is
    "heart": (ICONS["heart"], 2, []),
    "heartfull": (ICONS["heart"], 2, [heart_outline()]),
}
# A page button's two textures (mockup 13): focused, white with a dark icon; at rest, the ground at
# 40 % inside a 1.5 px line, the icon in the body colour
PAGE_BUTTON_STATES = {True: "focus", False: "nofocus"}
INK, BODY_INK, TEXT_INK, META_INK = (0x0A, 0x0B, 0x0E), (0xC9, 0xCC, 0xD3), (0xF4, 0xF5, 0xF7), (0xA3, 0xA7, 0xB0)


def page_button(glyph_spec, focused, ink=None):
    """A page button's background (94x64, 9-slice border 60,16,26,16) with its icon inside the
    left border, at 22,20. ink: the icon's colour at rest, when not the body colour."""
    strokes, width, fills = glyph_spec
    w, h = 94, 64
    base = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    body = Image.new("RGBA", (w, h), (0xF4, 0xF5, 0xF7, 255) if focused else (10, 11, 14, 102))
    base.paste(body, (0, 0), rounded_mask(w, h, 14))
    if not focused:
        outer = np.asarray(rounded_mask(w, h, 14), np.int16)
        inner = np.asarray(rounded_mask(w, h, 12.5, inset=1.5), np.int16)
        ring = Image.fromarray(np.clip(outer - inner, 0, 255).astype(np.uint8), "L")
        base.alpha_composite(Image.composite(Image.new("RGBA", (w, h), (0x2E, 0x32, 0x3B, 255)),
                                             Image.new("RGBA", (w, h), (0, 0, 0, 0)), ring))
    glyph = icon(24, strokes, width=width, fills=fills)
    tinted = Image.new("RGBA", (24, 24), (INK if focused else ink or BODY_INK) + (255,))
    tinted.putalpha(glyph.getchannel("A"))
    base.alpha_composite(tinted, (22, 20))
    return base


# Genre tiles on Inicio: the mockup's 240x120 grown like the cards beside them (as wide)
GENRE_TILE = (352, 176)
# The clock's corner: how dark at most, and up to what share of the way out (the clock sits
# within 0.44 of it)
CORNER_DARK, CORNER_FROM = 0.85, 0.3
# A landscape card (Seguir viendo, an episode) and its progress bar along its bottom; a still in the
# player's Episodios panel and its bar (build_textures)
CARD_SIZE, CARD_RADIUS, CARD_BAR = (352, 198), 14, 6
# (160x90 since the player's panels grew, 1 December 2026), the fill's curved start STILL_CURVE wide
STILL_ROW, STILL_ROW_RADIUS, STILL_BAR, STILL_CURVE = (160, 90), 12 * 160 / 288, 5, 7
# The hero's fades into the page (Home.xml, Mi lista's hero): from the left over 860 px of its 1400, and
# into the ground at its foot over its last 420 of 820
HERO_LEFT = [(0, 1.0), (0.28, 0.8), (1, 0)]
HERO_BOTTOM = [(0, 0), (0.55, 0.85), (1, 1.0)]


def build_textures():
    save(Image.new("RGBA", (8, 8), (255, 255, 255, 255)), "white.png")

    # Rounded masks for artwork (Kodi's diffuse stretches a mask to the control size).
    # Posters at 240x360, larger than the mockups draw them (the user's choice, spec Visual system)
    for name, (w, h, r) in {"poster": (240, 360, 12), "card": CARD_SIZE + (CARD_RADIUS,), "tile": (300, 225, 12),
                            "genre": GENRE_TILE + (14,)}.items():
        save(white(rounded_mask(w, h, r)), f"masks/{name}.png")

    # Card progress bar (mockups 03 and 25): the card's bottom 6 px, clipped by the card's own
    # corners as CSS overflow does: its ends are the card's curve itself. The bar's curve 1 px
    # inside the card's, as it was, left the card's edge stepping out where the bar starts. The fill
    # is the whole strip, revealed by Kodi's progress control up to the percentage; the track leaves
    # out the 14 px of the left corner, which the fill covers from 4 % on and the art leaves to it
    # (card-cut.png), so the fill's curve is the only layer there: under it, the art's would add up
    # into a light rim. Elsewhere the faint track lies over the art, as in the mockups (where the
    # two meet at the right corner, too faint to add up). Below 4 % the art is whole and
    # card-bar-left.png draws the track's start; whole, the bar has the art stop above it (card-top).
    # The cuts leave the art the bar's first row, under the opaque fill: their edges never meet at a
    # fractional place (the focus zoom, a row rising), where a seam would open between them.
    card = rounded_mask(*CARD_SIZE, CARD_RADIUS)
    w, h = CARD_SIZE
    for name, box in (("card-cut", (0, h - CARD_BAR + 1, CARD_RADIUS, h)), ("card-top", (0, h - CARD_BAR + 1, w, h))):
        cut = card.copy()
        cut.paste(0, box)
        save(white(cut), "masks/{}.png".format(name))
    strip = card.crop((0, h - CARD_BAR, w, h))
    save(white(strip), "shapes/card-bar.png")
    save(white(strip.crop((0, 0, CARD_RADIUS, CARD_BAR))), "shapes/card-bar-left.png")
    track = strip.copy()
    track.paste(0, (0, 0, CARD_RADIUS, CARD_BAR))
    save(white(track), "shapes/card-bar-track.png")
    # The Episodios panel's stills (PlayerIncludes.xml): 160x90, the 288x162 still's radius 12
    # scaled, its own mask so it is drawn 1:1, and its 5 px bar the same way, its fill in steps of
    # 16 px from 5 %: the track (its left 7 px the fill's, cut from the still too), the fill's left
    # end (9-slice, border 7), and from 95 % the whole strip, the still stopping above it
    row_still = rounded_mask(*STILL_ROW, STILL_ROW_RADIUS)
    save(white(row_still), "masks/still-row.png")
    w, h = STILL_ROW
    for name, box in (("still-row-cut", (0, h - STILL_BAR + 1, STILL_CURVE, h)),
                      ("still-row-top", (0, h - STILL_BAR + 1, w, h))):
        cut = row_still.copy()
        cut.paste(0, box)
        save(white(cut), "masks/{}.png".format(name))
    strip = row_still.crop((0, h - STILL_BAR, w, h))
    save(white(strip), "shapes/still-bar.png")
    save(white(strip.crop((0, 0, STILL_CURVE + 2, STILL_BAR))), "shapes/still-bar-left.png")
    track = strip.copy()
    track.paste(0, (0, 0, STILL_CURVE, STILL_BAR))
    save(white(track), "shapes/still-bar-track.png")
    # The carousel's dots (mockup 108): a 10 px dot drawn 1:1, and its halves, the ends of the pill
    # of the pick on show (CarouselIncludes.xml), which keeps round ends at every width.
    # The TV doubles the 1080p picture to 4K and sharpens it: a crisp 10 px circle came out ringed
    # and stepped up close. So the edge is soft (a 9.5 px disc blurred by 0.32 px) and its partly
    # covered pixels a little stronger (coverage to the power 0.75: Kodi blends in gamma space, where
    # light on dark looks thin). The pill's middle is a column Kodi stretches with the same edge
    # (pill-middle.png).
    dot, middle = soft_disc(10, 9.5, 0.32, 0.75)
    save(white(dot), "shapes/dot.png")
    save(white(dot.crop((0, 0, 5, 10))), "shapes/dot-left.png")
    save(white(dot.crop((5, 0, 10, 10))), "shapes/dot-right.png")
    save(white(middle), "shapes/pill-middle.png")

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
    # 16: Inicio's apps; 9: Ajustes' (AJUSTES_TILE)
    for r in (9, 12, 14, 16, 22, 56):
        size = 2 * (r + 6) + 8
        outer = np.asarray(rounded_mask(size, size, r + 4), np.int16)
        inner = np.asarray(rounded_mask(size, size, r, inset=4), np.int16)
        save(white(Image.fromarray(np.clip(outer - inner, 0, 255).astype(np.uint8), "L")), f"shapes/ring-r{r}.png")

    # Shadows (9-slice): focused card "0 28px 56px rgba(0,0,0,.6)", resting "0 10px 24px rgba(0,0,0,.35)".
    save(shadow(pad=84, sigma=28, alpha=0.6), "shadows/focus.png")
    save(shadow(pad=36, sigma=12, alpha=0.35), "shadows/rest.png")

    # Scrims and overlays (stretched strips).
    # The fades of artwork into the page are white with the fade in their alpha: the skin tints them
    # with the page's colour (colordiffuse="ground"), so they end on it in every mode
    save(gradient_strip(HERO_LEFT, 256, vertical=False, color=FADE), "scrims/hero-left.png")
    # Item pages (mockup 33): a stronger left scrim, so the meta line and its age badge read over a
    # bright backdrop: #0A0B0E, .9 at 36 %, .55 at 62 %, clear at its end (the board draws it 1000 px
    # wide; the skin stretches it to 1300, see PageArt in Includes.xml)
    save(gradient_strip([(0, 1.0), (0.36, 0.9), (0.62, 0.55), (1, 0)], 256, vertical=False, color=FADE),
         "scrims/page-left.png")
    save(gradient_strip(HERO_BOTTOM, 256, vertical=True, color=FADE), "scrims/hero-bottom.png")
    save(gradient_strip([(0, 0), (0.40, 0), (1, 0.7)], 256, vertical=True, color=(0, 0, 0)), "scrims/card.png")
    save(gradient_strip([(0, 0), (0.45, 0), (1, 0.68)], 256, vertical=True, color=(0, 0, 0)), "scrims/poster.png")
    # Under the top bar on the item pages (mockup 48): the ground from .6 at the top to clear, 150 px
    save(gradient_strip([(0, 0.6), (1, 0)], 256, vertical=True, color=FADE), "scrims/bar-top.png")
    # Behind the clock (720x250 at the top right): the ground colour from the corner, dark all
    # behind the clock and fading out beyond it, so the clock reads on bright art (design review).
    # Elliptical distance from the corner: CORNER_DARK up to CORNER_FROM, then a smooth fall to 0.
    ys, xs = np.mgrid[0:110, 0:320] + 0.5
    distance = np.hypot((320 - xs) / 320.0, ys / 110.0)
    fall = np.clip((distance - CORNER_FROM) / (1 - CORNER_FROM), 0, 1)
    alpha = (CORNER_DARK * (1 - fall * fall * (3 - 2 * fall)) * 255).round().astype(np.uint8)
    corner = Image.new("RGBA", (320, 110), FADE + (0,))
    corner.putalpha(Image.fromarray(alpha, "L"))
    save(corner, "scrims/corner.png")
    # Player bands (mockup 07): bottom rgba(5,6,8) 0 -> .82 at 55 % -> .92; the top uses it flipped.
    save(gradient_strip([(0, 0), (0.55, 0.82), (1, 0.92)], 256, vertical=True, color=(5, 6, 8)),
         "scrims/player-bottom.png")
    # The screensaver (mockups 40 and 41), full screen under the text. A little stronger than the
    # boards' (.82, .38 at 26 %, clear from 50 %): a real logo makes the text block taller than the
    # boards' name, and its line or plot then sat over bright art at 2:1 contrast
    save(gradient_strip([(0, 0), (0.45, 0), (0.70, 0.50), (1, 0.85)], 256, vertical=True),
         "scrims/screensaver-bottom.png")
    # Behind its clock, top right (drawn 1400x600): softer than the text's, the ground at .65 out to
    # .45 of the ellipse from the corner (all of the time and the date), then a long smooth fall to
    # clear, so over a bright sky it reads as shade rather than a patch
    ys, xs = np.mgrid[0:129, 0:300] + 0.5
    distance = np.hypot((300 - xs) / 300.0, ys / 129.0)
    fall = np.clip((distance - 0.45) / 0.55, 0, 1)
    alpha = (0.65 * (1 - fall * fall * (3 - 2 * fall)) * 255).round().astype(np.uint8)
    clock = Image.new("RGBA", (300, 129), (10, 11, 14, 0))
    clock.putalpha(Image.fromarray(alpha, "L"))
    save(clock, "scrims/screensaver-clock.png")

    build_rail()
    for name, (strokes, width, fills) in ACTION_ICONS.items():
        save(icon(24, strokes, width=width, fills=fills), f"icons/action-{name}.png")
    save(icon(12, [("line", [(5, 12.5), (9.5, 17), (19, 7.5)])], width=3), "icons/check-small.png")
    save(watched_badge(WATCHED_SIZE), "badges/watched.png")
    save(watched_badge(WATCHED_TAB_SIZE, radius=15, line=2, check=3.2), "badges/watched-tab.png")
    save(watched_badge(WATCHED_TAB_SIZE, radius=15, line=2, check=3.2, fill=1.0), "badges/watched-tab-on.png")
    save(icon(22, [], fills=[STAR]), "icons/star.png")

    # Page buttons (mockup 13): Kodi sizes a button to its label, but a button has no icon, so
    # each icon gets its own 9-slice background with the icon inside the left border
    # (border="60,16,26,16": icon at 22, label after it, 26 px right padding). As tall as the
    # button, so the icon is never stretched. Colours are baked in: icon and fill differ.
    for name in ("play", "restart", "trailer", "versions", "seen", "series", "more"):
        for focused in (True, False):
            save(page_button(ACTION_ICONS[name], focused), "buttons/{}-{}.png".format(name, PAGE_BUTTON_STATES[focused]))

    # Cast photos: 168 px circles with a 4 px focus ring outside them (9-slice, border = r + 6).
    save(white(rounded_mask(168, 168, 84)), "masks/circle.png")
    size = 2 * (84 + 6) + 8
    outer = np.asarray(rounded_mask(size, size, 88), np.int16)
    inner = np.asarray(rounded_mask(size, size, 84, inset=4), np.int16)
    save(white(Image.fromarray(np.clip(outer - inner, 0, 255).astype(np.uint8), "L")), "shapes/ring-r84.png")
    # Season tabs: pill fill and outline, radius 22 (9-slice, border = r + 2). The tabs draw them 44 px tall,
    # so they take the curve's 22 rows at the top and the bottom (border 24,22,24,22; their ring 28,26,28,26):
    # borders taller than their control overlap, a line across the pill in a fade (lint_skin.py)
    save(white(rounded_mask(2 * 24 + 8, 2 * 24 + 8, 22)), "shapes/r22.png")
    save(icon(20, [("line", [(5, 12), (19, 12)]), ("line", [(13, 6), (19, 12), (13, 18)])], width=2),
         "icons/arrow-right.png")
    # Busy spinner: a 270 degree arc, 4 px wide, rotated by the skin.
    arc = Image.new("L", (64 * SS, 64 * SS), 0)
    ImageDraw.Draw(arc).arc([2 * SS, 2 * SS, 62 * SS - 1, 62 * SS - 1], start=-90, end=180, fill=255, width=4 * SS)
    save(white(downsample(arc, (64, 64))), "icons/spinner.png")
    # Genre tiles (mockup 03, 352x176 here): linear-gradient(200deg, transparent 30%,
    # rgba(0,0,0,.6)) under the name, baked with the tile's own mask. Inset by 1 px, the art's
    # unshaded edge showed as a light line where the shade is darkest.
    w, h = GENRE_TILE
    shade = np.asarray(alpha_gradient(w, h, 200, [(0, 0), (0.3, 0), (1, 0.6)]), np.uint16)
    inside = np.asarray(rounded_mask(w, h, 14), np.uint16)
    scrim = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    scrim.putalpha(Image.fromarray((shade * inside // 255).astype(np.uint8), "L"))
    save(scrim, "scrims/genre.png")
    # Library tiles (mockup 27), as large: linear-gradient(0deg, rgba(10,11,14,.72),
    # rgba(10,11,14,.22)) over the art, under the centred name and count, baked with the same mask
    shade = np.asarray(alpha_gradient(w, h, 0, [(0, 0.72), (1, 0.22)]), np.uint16)
    scrim = Image.new("RGBA", (w, h), (10, 11, 14, 0))
    scrim.putalpha(Image.fromarray((shade * inside // 255).astype(np.uint8), "L"))
    save(scrim, "scrims/library.png")
    build_top10()
    skin_icon()
    build_search()
    print("textures written to", MEDIA)


# The rail (boards L41 to L43, Rail in Includes.xml): each place's icon, 32 px of line 1.8 of its 24
# units, drawn white for the skin to tint by state (quiet at rest, text on the place on show, ink on
# the focus's white pill), so the modes and Claro need no copies
RAIL_ICON, RAIL_STROKE = 32, 1.8
RAIL_PLACES = {"search": "search", "home": "home", "movies": "film", "shows": "tv", "anime": "torii",
               "docs": "globe", "mylist": "heart", "games": "gamepad", "settings": "settings"}  # place -> icon


# The rail open (its names, as Netflix's menu): the page's ground over the content, white here and tinted
# by the skin (colordiffuse="ground"), so it is dark in Oscuro and Negro and light in Claro. Drawn 880 px
# wide: nearly opaque under the icons and their names (0.96 to 40 %, 352 px), then a smoothstep to clear
# at its end, with no corner a linear stop would show as a band
RAIL_OPEN_SOLID, RAIL_OPEN_ALPHA = 0.4, 0.96


def build_rail():
    """The rail's icons, media/rail/<place>.png, and the panel under it while open, scrims/rail-open.png."""
    for place, name in RAIL_PLACES.items():
        save(icon(RAIL_ICON, ICONS[name], width=RAIL_STROKE), "rail/{}.png".format(place))
    t = np.linspace(0, 1, 65)
    fall = np.clip((t - RAIL_OPEN_SOLID) / (1 - RAIL_OPEN_SOLID), 0, 1)
    alpha = RAIL_OPEN_ALPHA * (1 - fall * fall * (3 - 2 * fall))
    save(gradient_strip(list(zip(t, alpha)), 512, vertical=False, color=FADE), "scrims/rail-open.png")


# Buscar (mockup 05): radial-gradient(circle at 78% 30%, rgba(47,154,168,.14), transparent 38%)
# over the ground. The circle reaches 38 % of the distance to the farthest corner: 637 px around
# (1498, 324). Drawn small with its alpha dithered, so Kodi's stretching shows no bands.
SEARCH_GLOW = {"centre": (1498, 324), "radius": 637, "color": (47, 154, 168), "alpha": 0.14, "size": 256}


def build_search():
    """Buscar's mic and Borrar icons, the keyboard dialog's large mic and the glow."""
    save(icon(28, MIC), "icons/mic.png")
    save(icon(28, BACKSPACE), "icons/backspace.png")
    save(icon(MIC_LARGE, MIC, width=1.6), "icons/mic-large.png")
    size = SEARCH_GLOW["size"]
    ys, xs = np.mgrid[0:size, 0:size] + 0.5
    distance = np.hypot(xs - size / 2, ys - size / 2) / (size / 2)
    alpha = np.clip(1 - distance, 0, 1) * SEARCH_GLOW["alpha"] * 255
    noise = np.random.default_rng(5).random((size, size)) - 0.5  # fixed seed: the same file every run
    image = Image.new("RGBA", (size, size), SEARCH_GLOW["color"] + (0,))
    image.putalpha(Image.fromarray(np.clip(np.round(alpha + noise), 0, 255).astype(np.uint8), "L"))
    save(image, "scrims/glow.png")


def alpha_gradient(w, h, angle, stops):
    """L mask of a CSS linear-gradient of alpha stops [(position 0..1, alpha 0..1)]."""
    ys, xs = np.mgrid[0:h, 0:w] + 0.5
    theta = np.radians(angle)
    dx, dy = np.sin(theta), -np.cos(theta)
    t = np.clip(((xs - w / 2) * dx + (ys - h / 2) * dy) / (abs(w * dx) + abs(h * dy)) + 0.5, 0, 1)
    alpha = np.interp(t, [p for p, _ in stops], [a for _, a in stops])
    return Image.fromarray((alpha * 255).round().astype(np.uint8), "L")


# Top 10 (mockup 03): the rank in the display font, #1D2027 inside a #5A606B line, behind the
# left of its poster. The mockup's 236 px digits and 3 px line grow with the posters as far as
# the 136 px beside each poster allows (about two thirds of a digit shows). "10" is drawn in
# the family's narrowest width, smaller and tighter, so its 0 still shows beside the poster.
# Every image is TOP10_BOX with the baseline at TOP10_BASELINE and the ink from x = 0, so the
# skin places them all alike (Top10Layouts in Includes.xml).
TOP10_SIZE, TOP10_TEN_SIZE, TOP10_LINE = 318, 262, 4
TOP10_BOX, TOP10_BASELINE = (244, 236), 228


def build_top10():
    from io import BytesIO
    from PIL import ImageFont
    narrow = BytesIO()
    instancer.instantiateVariableFont(TTFont(fetch("archivo", FONT_SOURCES["archivo"][0])),
                                      {"wdth": 62, "wght": 800}).save(narrow)
    w, h = TOP10_BOX
    for rank in range(1, 11):
        ten = rank == 10
        font = (ImageFont.truetype(BytesIO(narrow.getvalue()), TOP10_TEN_SIZE * SS) if ten
                else ImageFont.truetype(str(FONTS / "Archivo-ExpandedExtraBold.ttf"), TOP10_SIZE * SS))
        # Drawn on a larger canvas, then cut so the line's left edge is at 0. The line goes
        # outside the glyph: as wide as the mockup's centred one, the glyph a hair fuller.
        room = 3 * max(w, h) * SS
        glyph, outline = Image.new("L", (room, room), 0), Image.new("L", (room, room), 0)
        x, baseline = TOP10_LINE * SS * 2, 2 * h * SS
        for character in str(rank):
            ImageDraw.Draw(glyph).text((x, baseline), character, font=font, fill=255, anchor="ls")
            ImageDraw.Draw(outline).text((x, baseline), character, font=font, fill=255, anchor="ls",
                                         stroke_width=TOP10_LINE * SS, stroke_fill=255)
            # letter-spacing -0.04em as in the mockup; the 0 of 10 tucks under the 1's foot
            x += font.getlength(character) - (0.10 if ten else 0.04) * font.size
        left, top, right, bottom = outline.getbbox()
        assert right - left <= w * SS and baseline - top <= TOP10_BASELINE * SS \
            and bottom - baseline <= (h - TOP10_BASELINE) * SS, rank
        crop = (left, baseline - TOP10_BASELINE * SS, left + w * SS, baseline + (h - TOP10_BASELINE) * SS)
        # Two white layers the skin tints with the mode's colours: the line (the stroked shape,
        # rankedge) and the fill over it (the glyph, rankfill)
        save(white(downsample(outline.crop(crop), (w, h))), "top10/{}-line.png".format(rank))
        save(white(downsample(glyph.crop(crop), (w, h))), "top10/{}-fill.png".format(rank))
        stale = MEDIA / "top10" / "{}.png".format(rank)
        if stale.exists():
            stale.unlink()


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


# ----- fallback artwork ------------------------------------------------------------

# Tones from the mockups' palette (angle in degrees, [(position, hex)]), for items the
# server has no art for. The plugin picks one per title or series, always the same.
TONES = [
    (180, [(0, "#16243f"), (0.5, "#8c5b74"), (1, "#0b171b")]),
    (170, [(0, "#f4c27a"), (0.45, "#d9844f"), (1, "#2a1510")]),
    (180, [(0, "#b7c4b4"), (0.5, "#2e4637"), (1, "#121c16")]),
    (170, [(0, "#ffb6a3"), (0.45, "#e86f86"), (1, "#5a2a5e")]),
    (190, [(0, "#0b3a4a"), (0.52, "#127c86"), (1, "#9fe0d4")]),
    (180, [(0, "#e3edf5"), (0.42, "#9fbbd3"), (1, "#1a2738")]),
    (135, [(0, "#0b0b0b"), (0.5, "#2a0a0a"), (1, "#8f1a1a")]),
    (175, [(0, "#ffd58a"), (0.34, "#f0a04b"), (1, "#2b2414")]),
    (185, [(0, "#c9e27b"), (0.45, "#4f8f3a"), (1, "#143a22")]),
    (160, [(0, "#b4b9be"), (0.5, "#6b7177"), (1, "#24282c")]),
    (200, [(0, "#12081f"), (0.4, "#3b1260"), (1, "#d43f8d")]),
    (175, [(0, "#a8e6e0"), (0.45, "#2f9aa8"), (1, "#0d3b4f")]),
]


def linear_gradient(w, h, angle, stops):
    ys, xs = np.mgrid[0:h, 0:w] + 0.5
    theta = np.radians(angle)
    dx, dy = np.sin(theta), -np.cos(theta)
    t = np.clip(((xs - w / 2) * dx + (ys - h / 2) * dy) / (abs(w * dx) + abs(h * dy)) + 0.5, 0, 1)
    positions = [p for p, _ in stops]
    rgb = [[int(c[i:i + 2], 16) for i in (1, 3, 5)] for _, c in stops]
    out = np.stack([np.interp(t, positions, [c[k] for c in rgb]) for k in range(3)], axis=-1)
    return Image.fromarray(out.round().astype(np.uint8), "RGB")


def build_fallbacks():
    for index, (angle, stops) in enumerate(TONES):
        save_path = MEDIA / "fallback" / "tone-{:02d}.jpg".format(index)
        save_path.parent.mkdir(parents=True, exist_ok=True)
        linear_gradient(480, 270, angle, stops).save(save_path, quality=90)
    print(len(TONES), "fallback tones written")


# ----- font metrics for the plugin ----------------------------------------------------

METRICS = REPO / "addons" / "script.module.kodyfin" / "lib" / "kodyfin" / "metrics.py"
METRIC_FONTS = {"inter-semibold": "Inter-SemiBold.ttf", "inter-regular": "Inter-Regular.ttf",
                "jetbrainsmono-medium": "JetBrainsMono-Medium.ttf",
                "archivo-expanded": "Archivo-ExpandedExtraBold.ttf"}  # library tiles' names
# Latin-1, Latin Extended-A and the punctuation our texts use
METRIC_CHARS = [chr(c) for c in list(range(0x20, 0x7F)) + list(range(0xA0, 0x180))] + list("–—‘’“”«»…·•−")
# The spaces that pad a label to a width (kodyfin.pages): the thin and the hair space. Measured
# too, but left out of the width of a character missing, which the others give
PAD_CHARS = ["\u2009", "\u200a"]


def build_metrics():
    lines = ['"""Advance widths of the skin\'s fonts, so the plugin can size buttons to their text.',
             "",
             "Kodi cannot size a list item to its label, so the plugin measures labels with these",
             "widths and the skin has one layout per width. Written by tools/skin_assets.py metrics.",
             '"""',
             "",
             "# font -> (units per em, width of a character missing below, {character: advance width})",
             "FONTS = {"]
    for key, filename in METRIC_FONTS.items():
        font = TTFont(FONTS / filename)
        cmap, metrics = font.getBestCmap(), font["hmtx"].metrics
        widths = {ch: metrics[cmap[ord(ch)]][0] for ch in METRIC_CHARS if ord(ch) in cmap}
        average = round(sum(widths.values()) / len(widths))
        widths.update((ch, metrics[cmap[ord(ch)]][0]) for ch in PAD_CHARS if ord(ch) in cmap)
        body = ", ".join("{!r}: {}".format(ch, width) for ch, width in widths.items())
        lines.append("    {!r}: ({}, {}, {{{}}}),".format(key, font["head"].unitsPerEm, average, body))
    lines += ["}", "", "",
              "def text_width(text, font, size):",
              '    """Width in pixels of text set in one of FONTS at size px, before Kodi\'s rendering."""',
              "    units, missing, widths = FONTS[font]",
              "    return sum(widths.get(ch, missing) for ch in text or \"\") * size / float(units)",
              ""]
    METRICS.write_text("\n".join(lines), encoding="utf-8", newline="\n")
    print("metrics written to", METRICS.relative_to(REPO))


# ----- list layouts per width ----------------------------------------------------------

def build_layouts():
    """1080i/Layouts.xml: a season tab layout for every width a page can ask for."""
    sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
    from kodyfin import pages

    def layouts(include, piece, limits, gap, height, text_offset, default, chooser):
        out = ['  <include name="{}">'.format(include)]
        widths = list(range(limits[0], limits[1] + 1, pages.WIDTH_STEP))
        for place, width in enumerate(widths + [default]):
            # Kodi re-picks a list's layout only when the one in use stops matching, so a fallback
            # without a condition, once picked, would stay: it holds only while the property is empty.
            # The fallback is the last one by its place: "width is default" also held for the regular
            # layout of the same width (Python keeps one object for each small int), which so lost
            # its own condition, and a page asking for it got Kodi's failsafe, the first, narrowest one.
            condition = (' condition="String.IsEmpty({})"'.format(chooser) if place == len(widths)
                         else ' condition="String.IsEqual({},{})"'.format(chooser, width))
            for tag, focused in (("itemlayout", "false"), ("focusedlayout", "true")):
                out.append('    <{tag} width="{lw}" height="{h}"{c}><include content="{p}"><param name="w" value="{w}"/>'
                           '<param name="text_w" value="{tw}"/><param name="focused" value="{f}"/></include></{tag}>'
                           .format(tag=tag, lw=width + gap, h=height, c=condition, p=piece, w=width,
                                   tw=width - text_offset, f=focused))
        out.append("  </include>")
        return out

    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             "<!-- Written by tools/skin_assets.py layouts. Kodi picks a list's layout for the whole",
             "     list (its condition is not evaluated per item), so the season tabs of a page share",
             "     one width: the plugin measures the widest tab with kodyfin.metrics and sets",
             "     Container.Property(kodyfin.tabw). The last layout is the fallback. -->",
             "<includes>"]
    lines += layouts("SeasonTabLayouts", "SeasonTab", pages.TAB_WIDTHS, 14, 52, 40, 200,
                     "Container.Property(kodyfin.tabw)")
    lines.append("</includes>")
    path = SKIN / "1080i" / "Layouts.xml"
    path.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    print("layouts written to", path.relative_to(REPO))


# ----- rows: what Kodi cannot look up by a computed id ---------------------------------------

# The row in focus sits right under the hero; the next one peeks in.
ROW_LABEL_TOP = 454
# A row title's 40 px and its descenders: Inter's g reaches 42.5 px down at 32 px (Kodi sets the
# baseline at the font's bounding box, 1.11 em, and a grouplist clips at its height)
ROW_TITLE_ROOM = 48
# The content's left margin beside the rail (boards L41 to L43): 168, the rail's 112 and a 56 px
# gutter. A list sits 4 px further left (its layouts leave that room for the focus ring) and runs to
# the right edge.
CONTENT_LEFT = 168
ROW_LIST_LEFT, ROW_LIST_WIDTH = CONTENT_LEFT - 4, 1920 - (CONTENT_LEFT - 4)
Row = namedtuple("Row", "id kind title path ready hide")
PLUGIN_ROW = "plugin://plugin.video.kodyfin/?row="
# Rows of posters reload when something is watched: their marks change, and the daily rows leave
# out what was watched since. kodyfin.watched reloads them all (an account changed, Trakt's marks,
# a rating); each row also carries its own kodyfin.w.<list id>, which the service sets for the rows
# that show a title just played (kodyfin.shown: the row's call notes its cards, list=<list id>), so
# a film that ended reloads one or two rows, not every row reached (spec: Performance).


def watched(list_id):
    return ("&w=$INFO[Window(Home).Property(kodyfin.watched)]$INFO[Window(Home).Property(kodyfin.w.{0})]"
            "&list={0}").format(list_id)
# Bibliotecas: a tile per library, in server order (?row=libraries). After it, a row per library
# with its newest items, LIBRARY_ROWS at most: row j is named by tile j (its label, and its
# rowpath, empty for the library Novedades en pelis already shows, whose row then folds away).
LIBRARIES_LIST, LIBRARY_BASE, LIBRARY_ROWS = 5900, 6000, 16
# Inicio's carousel (mockup 108, Home.xml and CarouselIncludes.xml): its list holds today's picks
# (about 8) and never takes the focus, off screen; the carousel shows its current item over the whole
# top of Inicio, and the next one, preloaded, in a layer that fades in over it. Ver ficha (PICK_CARD)
# takes the focus: OK opens the pick's page, Left and Right move the list (Control.Move wraps around),
# so no request and no plugin call. Ajustes' switch for it is the old row's (kodyfin.hiderow.pick).
PICK_LIST, PICK_CARD = 5050, 5052
# Elegidas para ti (mockup 100): the titles Gemini chose today, each with its reason under it. Its
# path, and the carousel's, carry Window(Home)'s kodyfin.ai, which the service changes with the answer.
CHOSEN_LIST = 5350
AI = "&ai=$INFO[Window(Home).Property(kodyfin.ai)]"
# Filas temáticas (mockup 119): up to three rows Gemini names each day (kodyfin.themes), plain poster
# rows titled by their first item's rowtitle, with Elegidas para ti's quiet note. They sit among the
# recommendation rows: after Porque viste, after Novedades en series and after De tus géneros. One
# switch in Ajustes hides all three.
THEME_LISTS = (5360, 5370, 5380)


def theme_row(n):
    list_id = THEME_LISTS[n - 1]
    return Row(list_id, "themed", "$INFO[Container({}).ListItemAbsolute(0).Property(rowtitle)]".format(list_id),
               PLUGIN_ROW + "theme&n={}".format(n) + watched(list_id) + AI, None, HIDE_ROW("themes"))
CAROUSEL_PATH = PLUGIN_ROW + "pick" + watched(PICK_LIST) + AI
CAROUSEL_HIDE = "kodyfin.hiderow.pick"
# Aplicaciones (boards L21 to L28): the TV's apps, the first row, right under the carousel
# (?row=apps, kodyfin.apps; AppsIncludes.xml). Its path carries Window(Home)'s kodyfin.apps, which the
# service and the plugin change with the row; it lists from a file in the profile and asks no server,
# so it is never held. While it has the focus the carousel stays on show above it (CarouselOn), as
# the boards draw it; the hero comes with Seguir viendo. OK opens the app from the skin itself:
# StartAndroidActivity with the tile's own parameters (its launch property), the service told first
# (NotifyAll), so the app opens as OK is let go, with no Python in between; on a computer only the
# service hears of it.
APPS_LIST = 5020
YOUTUBE_LIST = 5010
# "Recomendado", "en YouTube" beside it (board L20): YouTube's recommended channel, whatever the companion
# says its name is
YOUTUBE_TITLE, YOUTUBE_NOTE = 31996, 31997
LIVE_LIST = 5030  # En directo's row (spec: En directo), after YouTube's
APPS_PATH = PLUGIN_ROW + "apps&v=$INFO[Window(Home).Property(kodyfin.apps)]"
APPS_OPEN = ("NotifyAll(service.kodyfin,app.$INFO[ListItem.Property(package)])",
             "StartAndroidActivity($INFO[ListItem.Property(launch)])")


def library_tile(j, field):
    return "Container({}).ListItemAbsolute({}).{}".format(LIBRARIES_LIST, j, field)


# Ajustes › Inicio hides a row with a switch: the settings window sets the skin's
# kodyfin.hiderow.<name> while it is off (unset, the row shows). Seguir viendo always shows, and the
# library rows follow the libraries Ajustes leaves out (the plugin's), not a switch.
HIDE_ROW = "kodyfin.hiderow.{}".format

# Inicio, top to bottom (spec: Inicio rows): Row(list id, kind, title, path, ready, hide). A row
# loads once ready holds and it is open: the first INICIO_FIRST from the start, the others once the
# focus has come within INICIO_AHEAD rows (kodyfin.home.reach, the furthest row reached) or the idle
# preload got to them (kodyfin.home.preload, Timers.xml's iniciopreload: one row at a time while
# nobody presses a key). One with nothing folds away, and Up and Down pass over it: Kodi follows an
# unfocusable control's own navigation. hide: the skin bool that hides it, as if it had nothing.
INICIO = (
    Row(APPS_LIST, "apps", "$LOCALIZE[31431]", APPS_PATH, None, None),
    Row(5000, "cards", "$LOCALIZE[31010]", PLUGIN_ROW + "continue&refresh=$INFO[Window(Home).Property(kodyfin.refresh)]", None, None),
    # YouTube's recommended videos on the TV, as the companion syncs them (the plugin's youtuberow.py): the
    # service lists them again when they change (kodyfin.youtube). Cards as Seguir viendo's other services':
    # OK opens YouTube on the video through the companion, from the skin itself
    Row(YOUTUBE_LIST, "videos", "$LOCALIZE[{}]".format(YOUTUBE_TITLE),
        PLUGIN_ROW + "youtube&v=$INFO[Window(Home).Property(kodyfin.youtube)]",
        None, HIDE_ROW("youtube")),
    # En directo (spec: En directo; the plugin's livepage.py): the channels watched last and one of each
    # category, what is on them now. It lists from the service's guide, no request, and lists again when what
    # it shows changes (kodyfin.live.v, the service's), so it is never held; it waits as YouTube's does
    Row(LIVE_LIST, "cards", "$LOCALIZE[31930]", PLUGIN_ROW + "live&v=$INFO[Window(Home).Property(kodyfin.live.v)]", None,
        HIDE_ROW("live")),
    Row(5300, "top10", "$LOCALIZE[31013]", PLUGIN_ROW + "top10" + watched(5300), None, HIDE_ROW("top10")),
    Row(CHOSEN_LIST, "reasons", "$LOCALIZE[31670]", PLUGIN_ROW + "chosen" + watched(CHOSEN_LIST) + AI, None, HIDE_ROW("chosen")),
    Row(5400, "posters", "$INFO[Container(5400).ListItemAbsolute(0).Property(rowtitle)]", PLUGIN_ROW + "because" + watched(5400), None,
        HIDE_ROW("because")),
    theme_row(1),
    Row(5500, "posters", "$LOCALIZE[31014]", PLUGIN_ROW + "recommended" + watched(5500), None, HIDE_ROW("recommended")),
    Row(5100, "posters", "$LOCALIZE[31011]", PLUGIN_ROW + "latest_movies" + watched(5100), None, HIDE_ROW("latest_movies")),
    Row(5200, "posters", "$LOCALIZE[31012]", PLUGIN_ROW + "latest_shows" + watched(5200), None, HIDE_ROW("latest_shows")),
    theme_row(2),
    Row(5600, "genres", "$LOCALIZE[31015]", PLUGIN_ROW + "genres", None, HIDE_ROW("genres")),
    Row(5700, "posters", "$LOCALIZE[31016]", PLUGIN_ROW + "unwatched" + watched(5700), None, HIDE_ROW("unwatched")),
    theme_row(3),
    Row(5800, "posters", "$LOCALIZE[31017]", PLUGIN_ROW + "saga" + watched(5800), None, HIDE_ROW("saga")),
    # kodyfin.libraries: Ajustes changes it when the libraries Inicio shows change
    Row(LIBRARIES_LIST, "libraries", "$LOCALIZE[31180]",
        PLUGIN_ROW + "libraries&shown=$INFO[Window(Home).Property(kodyfin.libraries)]", None, HIDE_ROW("libraries")),
) + tuple(Row(LIBRARY_BASE + j, "posters", "$INFO[{}]".format(library_tile(j, "Label")),
              "$INFO[{}]".format(library_tile(j, "Property(rowpath)")) + watched(LIBRARY_BASE + j),
              "!String.IsEmpty({})".format(library_tile(j, "Property(rowpath)")), None)
          for j in range(LIBRARY_ROWS))
# A hidden row asks for nothing: its path goes empty. Bibliotecas still loads, hidden: its tiles
# name the library rows after it (library_tile).
FEEDS_OTHERS = {LIBRARIES_LIST}
# Per kind: the list's top under the row's title, its height (past the focused card's picture box,
# decoded whole: posters 4 + 450, cards 4 + 270, as a list clips before its items' animations; see
# PosterPictureSharp in Includes.xml), the row's pitch (title to next title), its movement (one below the whole items that fit: 4 cards, tiles or Top 10 titles; 7
# posters show whole, but the seventh ends at the screen's edge, which would cut its zoom and ring,
# so the focus stops at the sixth; see Home.xml) and its layouts
INICIO_KINDS = {
    # The apps: tiles of 320x180 (Android TV's banners), 24 px apart, title to title 264 (under the
    # carousel the title at 506, Seguir viendo's at 770, its captions ending at 1060). Five show
    # whole, the fifth ending at 1792, the sixth peeking: the focus walks along a row of five or
    # fewer, and in a longer one stays at its first place until the row's last five (movement 4),
    # never on the tile the edge cuts. The list is 368 tall, past the tiles: their banner is a control of
    # 640x360 drawn at half (HalfSize), and a list clips what it draws to its rect in its items'
    # coordinates before their animations, so at 188 it cut the banners in half
    "apps": (50, 368, 264, 4, "AppLayouts"),
    "cards": (50, 274, 320, 3, "CardLayouts"),
    # YouTube's videos (board L20): Seguir viendo's cards, their caption the video's title and a second line
    # under it, the channel and the length; the list 10 px taller, as the focus's zoom takes that line lower
    "videos": (50, 284, 348, 3, "VideoLayouts"),
    "top10": (60, 454, 460, 3, "Top10Layouts"),
    "posters": (60, 454, 460, 5, "PosterLayouts"),
    # A themed row: posters, its title Gemini's name with a quiet note (ROW_HINTS)
    "themed": (60, 454, 460, 5, "PosterLayouts"),
    # Posters with their reason under them, two lines (AiIncludes.xml)
    "reasons": (60, 454, 524, 5, "ReasonLayouts"),
    "genres": (50, 184, 266, 3, "GenreLayouts"),
    "libraries": (50, 184, 266, 3, "LibraryLayouts"),
}
INICIO_AHEAD = 4
# The apps (a file, no server) and the five rows after them, as before the apps came, past the two that wait
INICIO_FIRST = 8
# Rows among the first that still wait as the later ones do, never asked on Inicio's load: YouTube's and En
# directo's (files, but each one more plugin call where Inicio's first share three at a time). YouTube's opens
# as the focus comes to Seguir viendo, or as the idle preload's first step, a step of its own; En directo's a
# row later, as the focus comes to YouTube's, or as the preload's second step (first_reach)
INICIO_WAITS = {YOUTUBE_LIST, LIVE_LIST}
# Rows away from the focus sleep: a row's list and title hide by their own <visible
# allowhiddenfocus="true">, and Kodi does not process a hidden control (no item's conditions,
# layouts or pictures worked out every frame), while the list keeps its items, its place and its
# pictures (hiding frees nothing), still takes the focus once it holds items, still moves
# (Control.Move) and still loads a new path: CGUIBaseContainer::UpdateVisibility gives up only when
# CGUIControl::CanFocus fails, which allowhiddenfocus keeps true (Kodi 21 and 22). A row is awake
# from the one above the focus (fading out as the focus leaves it) to INICIO_AWAKE under it: the row
# that peeks in at the bottom and the one after it, which the next Down brings in. Folded rows take no
# room, so the row under an awake folded one is awake too: the first row with items under the focus,
# the one that peeks in, is always awake, past any number folded.
# While the keys rest, the rows to INICIO_AWAKE_RESTING under the focus wake for a moment (Timers.xml's
# inicioahead), so their cards' pictures are made before a walk reaches them; then they sleep again,
# keeping them. Asleep, a row still loads what the timers' steps give it (the preload's, far from the
# focus). Every row worked out every frame made the Streamer's frames slow enough for Kodi's door for
# add-ons' calls (CApplication::FrameMove, JellyCon polling every 100 ms) to hold Inicio at 10 frames a
# second; five rows under the focus left a seventh of a walk's frames over 25 ms, two 6 % (fpsdiag
# compare on the TV, 2 December 2026; spec: Performance).
INICIO_AWAKE = 2
INICIO_AWAKE_RESTING = 5
# What reloads a row: Home's properties that the service and the plugin bump (kodyfin.watched, the
# row's own kodyfin.w.<list id>, kodyfin.ai). A row's path carries copies of them instead
# (kodyfin.held.<list id>.<name>), so it loads again only when Timers.xml copies the new values: at
# once for a row near the focus (from the row above it to INICIO_AHEAD under it: inicionear), else
# when the idle preload gets to it (iniciopreload), one row at a time: after kodyfin.watched,
# Inicio's rows load again one at a time, not all at once. A row's values go over together, so it
# loads once. Seguir viendo (kodyfin.refresh), Bibliotecas (kodyfin.libraries) and the carousel ask
# at once, as before.
#
# What decides it costs nothing per frame: the rows' paths keep conditions as plain as before (the
# row opened, Ajustes' switch), and the comparisons live in the timers' own conditions, which Kodi
# reads every half second. Held as the visibility of Home's controls, read every frame, they made the
# Streamer draw Inicio at 9 frames a second while the focus moved.
INICIO_STAMPS = (("watched", "kodyfin.watched"), ("w", "kodyfin.w.{}"), ("ai", "kodyfin.ai"))
# A second since Home first showed after the skin loaded (Timers.xml's inicioskin, which never stops)
SKIN_LOADED = "Integer.IsGreater(Skin.TimerElapsedSecs(inicioskin),0)"
# Timers.xml's part written by build_rows, between these lines
TIMERS_BEGIN = "  <!-- ===== Inicio's rows: written by tools/skin_assets.py rows; change them there ===== -->"
TIMERS_END = "  <!-- ===== end of what tools/skin_assets.py rows writes ===== -->"


def stamps(spec):
    """(held, live) for each Home property in a row's path that reloads it (INICIO_STAMPS)."""
    return [("kodyfin.held.{}.{}".format(spec.id, name), live.format(spec.id))
            for name, live in INICIO_STAMPS if "Property({})".format(live.format(spec.id)) in spec.path]


def held_path(spec):
    """The row's path reading the copies of its values (stamps), not the live ones."""
    path = spec.path
    for held, live in stamps(spec):
        path = path.replace("Property({})".format(live), "Property({})".format(held))
    return path
# OK: Seguir viendo plays at once; a poster opens its page (the time makes each opening a new
# path: with the same one, Kodi's "return" keeps the window where it was); a genre or library
# tile its grid.
ITEM_PATH = ("plugin://plugin.video.kodyfin/?page=item&id=$INFO[ListItem.Property(id)]"
             "&kind=$INFO[ListItem.Property(kind)]&t=$INFO[System.Time(hh:mm:ss)]")
ITEM_PAGE = "ActivateWindow(Videos,{},return)".format(ITEM_PATH)
# The page's skeleton (spec: Performance, Page speed): what the card already has goes to Window(Home) as OK
# opens its page, so the video window draws its backdrop, logo or title and plot the moment it opens, under
# what the listing then brings (MyVideoNav.xml's PageOpening). Its path names the opening: the same text as
# ActivateWindow's, worked out in the same frame. $ESCINFO quotes what may hold commas or quotes. The plot
# only from a row's card, fitted to the hero's box as the film page fits its own (fit.HERO, fit.MOVIE).
ITEM_OPENING = ["SetProperty(kodyfin.open.path,{},home)".format(ITEM_PATH),
                "SetProperty(kodyfin.open.kind,$INFO[ListItem.Property(kind)],home)",
                "SetProperty(kodyfin.open.fanart,$ESCINFO[ListItem.Art(fanart)],home)",
                "SetProperty(kodyfin.open.logo,$ESCINFO[ListItem.Art(clearlogo)],home)",
                "SetProperty(kodyfin.open.title,$ESCINFO[ListItem.Label],home)",
                "SetProperty(kodyfin.open.titlesize,$INFO[ListItem.Property(titlesize)],home)",
                "SetProperty(kodyfin.open.plot,$ESCINFO[ListItem.Property(plot)],home)"]
TILE_GRID = "ActivateWindow(Videos,$INFO[ListItem.Property(path)]&t=$INFO[System.Time(hh:mm:ss)],return)"
INICIO_OPEN = {"apps": APPS_OPEN, "cards": "RunPlugin($INFO[ListItem.FileNameAndPath])",
               "videos": "RunPlugin($INFO[ListItem.FileNameAndPath])", "top10": ITEM_PAGE,
               "posters": ITEM_PAGE,
               "themed": ITEM_PAGE, "reasons": ITEM_PAGE, "genres": TILE_GRID, "libraries": TILE_GRID}
# A title of the user's services in a recommendation row (kodyfin.outside, ListItem.Property(kind) elsewhere):
# OK opens its dialog (the plugin's action=missing), as on the person page
OUTSIDE = "String.IsEqual(ListItem.Property(kind),elsewhere)"
OUTSIDE_OPEN = "RunPlugin($INFO[ListItem.FileNameAndPath])"
# Another service's card in Seguir viendo (the plugin's servicecards.py, ListItem.Property(kind) service): OK
# opens its app on it through the companion (its launch: StartAndroidActivity's parameters), with no Python
# in between, as an app's tile does; the service hears of it first (coming back, the focus waits on the
# card), and on a computer, where nothing opens, logs it. Never while something plays or waits paused behind
# Inicio (a page opened from the player, its rail's Inicio): an app over Kodi pauses it, and Kodi coming back
# plays it again (SERVICE_IDLE)
SERVICE_CARD = "String.IsEqual(ListItem.Property(kind),service)"
SERVICE_IDLE = "!Player.HasMedia"
SERVICE_OPEN = ("NotifyAll(service.kodyfin,card.$INFO[ListItem.Property(package)])",
                "StartAndroidActivity($INFO[ListItem.Property(launch)])")
# Tiles: their hero says what OK opens (HeroIsTile)
TILE_ROWS = [row.id for row in INICIO if row.kind in ("genres", "libraries")]
# Left from a row's first title, and Back at the end of Inicio's way back (the first row's first
# title, or Ver ficha): the rail on Inicio, the place on show (board L42; Rail in Includes.xml)
INICIO_BAR = 9003
# Back on a row below the first: Home's hidden button that sends the focus to the first row
INICIO_TO_FIRST = 5092
# A window that opens Home may name a button for its 9900 to go to first (Inicio's pill elsewhere,
# and Buscar's Back on the bar: 5091, Inicio from its start)
HOME_FOCUS = "Window.Property(kodyfin.homefocus)"


def inicio(lines):
    """Inicio's carousel and rows (INICIO) and the actions that name them all, for Home.xml's
    buttons 9900 (where focus belongs) and 5091 (Inicio from its start)."""
    from xml.sax.saxutils import escape
    ids = [spec.id for spec in INICIO]
    hide = {spec.id: spec.hide for spec in INICIO}
    focus = {spec.id: spec.id for spec in INICIO}

    def enter(i):
        """SetFocus's parameters to enter row i at its first title."""
        return "{},0,absolute".format(i)
    pitch = [INICIO_KINDS[spec.kind][2] for spec in INICIO]
    row, reach = "Window.Property(kodyfin.home.row)", "Window(Home).Property(kodyfin.home.reach)"
    # A list's own items (the placeholder fade, the reset to its first item), and what the rest
    # reads: a row hidden by its switch counts as one with nothing, whatever it still holds (a
    # list whose path goes empty keeps its items: Kodi starts no job for an empty path)
    has = "Integer.IsGreater(Container({}).NumItems,0)".format

    def hidden(i):
        return "Skin.HasSetting({})".format(hide[i]) if hide[i] else ""

    def shown(i):
        return has(i) + (" + !" + hidden(i) if hide[i] else "")

    def none(i):
        empty = "Integer.IsEqual(Container({}).NumItems,0)".format(i)
        return "[{} | {}]".format(empty, hidden(i)) if hide[i] else empty

    # When a row asks for its items (INICIO_FIRST, INICIO_STAMPS). Window(Home) by name: the timers
    # read these in Kodi's default context, a dialog's when one is on top.
    home = "Window(Home).Property({})".format
    at = home("kodyfin.home.row")

    def wanted(spec):
        """Its library is there and Ajustes shows it (Bibliotecas loads hidden: it names the rows after it)."""
        return ([spec.ready] if spec.ready else []) + (
            ["!" + hidden(spec.id)] if spec.hide and spec.id not in FEEDS_OTHERS else [])

    def first_reach(k):
        """kodyfin.home.reach from which row k is open: the focus within INICIO_AHEAD rows of it, or
        the idle preload, which opens a row by raising it so. A row that waits among the first opens a
        step after the one waiting before it, so the preload opens each in a step of its own."""
        if k < INICIO_FIRST and INICIO[k].id in INICIO_WAITS:
            return 1 + sum(1 for spec in INICIO[:k] if spec.id in INICIO_WAITS)
        return max(1, k - INICIO_AHEAD)

    def opened(k):
        """Row k is open: None for the first ones, open from the start. The others wait for the
        first second of Timers.xml's inicioskin, which clears kodyfin.home.reach as Home first shows
        after a skin load: a reload keeps Home's properties, not what its lists hold."""
        if k < INICIO_FIRST and INICIO[k].id not in INICIO_WAITS:
            return None
        return "[{} + Integer.IsGreaterOrEqual({},{})]".format(SKIN_LOADED, reach, first_reach(k))

    def changed(spec):
        """A value that reloads the row is not the copy its path carries (for the timers, read every
        half second; never in a path, read every frame)."""
        return ["!String.IsEqual({},{})".format(home(held), home(live)) for held, live in stamps(spec)]

    def near(k):
        """The focus is on the row under row k, on it, or up to INICIO_AHEAD rows above it
        (kodyfin.home.row is the row in focus, 0 on the carousel)."""
        return " + ".join((["Integer.IsGreaterOrEqual({},{})".format(at, k - INICIO_AHEAD)] if k > INICIO_AHEAD else [])
                          + ["!Integer.IsGreater({},{})".format(at, k + 1)])

    def asks(k, spec):
        """The conditions of row k's path (empty while one fails), as plain as Kodi reads them: every
        frame, for every row."""
        return [condition for condition in [opened(k)] if condition] + wanted(spec)

    def awake(k, spec):
        """Row k is worked out every frame (INICIO_AWAKE): from the row above the focus to
        INICIO_AWAKE under it; under an awake folded row (the row that peeks in is the first with
        items, past any folded: Kodi has worked out the rows above this one already this frame, so
        Control.IsVisible reads theirs); to INICIO_AWAKE_RESTING under the focus for a moment while the keys rest
        (kodyfin.home.ahead, Timers.xml's inicioahead); and while it is the preload's step
        (kodyfin.home.next names it until the next step, after it has loaded). Asleep it would still
        load (allowhiddenfocus), but its cards' layouts and pictures would wait for the walk that
        wakes it; made while nobody presses a key, they stay while it sleeps (hiding frees nothing).
        Bibliotecas, which names the library rows, stays awake while Ajustes hides it: disabled then,
        a hidden list could not take the focus, and so would load nothing. Read every frame for every
        row: plain comparisons, none of the held copies, the first that holds ends it."""
        window = ["!Integer.IsGreater({},{})".format(at, k + 1)]
        if k > INICIO_AWAKE:
            window.append("Integer.IsGreaterOrEqual({},{})".format(at, k - INICIO_AWAKE))
        terms = ["[{}]".format(" + ".join(window))]
        if k >= 1:
            terms.append("[Control.IsVisible({0}) + $EXP[InicioEmpty{0}]]".format(ids[k - 1]))
        resting = ["String.IsEqual({},1)".format(home("kodyfin.home.ahead")), "!Integer.IsGreater({},{})".format(at, k + 1)]
        if k > INICIO_AWAKE_RESTING:
            resting.append("Integer.IsGreaterOrEqual({},{})".format(at, k - INICIO_AWAKE_RESTING))
        terms += ["[{}]".format(" + ".join(resting)), "String.IsEqual({},{})".format(home("kodyfin.home.next"), spec.id)]
        if spec.id in FEEDS_OTHERS and spec.hide:
            terms.append(hidden(spec.id))
        return " | ".join(terms)

    def copies(spec, tag, condition):
        """A control's actions copying the row's values into the copies its path carries, with the
        action that opens it, so a row opened by the focus loads once and with them."""
        return ['<{0} condition="{1}">SetProperty({2},$INFO[{3}],home)</{0}>'.format(tag, condition, held, home(live))
                for held, live in stamps(spec)]

    slide = '<animation effect="slide" end="0,-{}" time="240" tween="cubic" easing="inout" condition="{}">Conditional</animation>'

    carousel_hidden = "Skin.HasSetting({})".format(CAROUSEL_HIDE)
    lines.append("")
    lines.append("  <!-- ===== Inicio's carousel (mockup 108): shown while today's picks have loaded and Ajustes")
    lines.append("       has not turned it off; on, while it is the place last in focus (lastrow), which Inicio")
    lines.append("       opens on. Its list feeds the carousel (CarouselIncludes.xml) from off screen. ===== -->")
    lines.append('  <expression name="CarouselShown">[{} + !{}]</expression>'.format(has(PICK_LIST), carousel_hidden))
    # On show while it or the apps under it (L27) are the place last in focus
    lines.append('  <expression name="CarouselOn">[[String.IsEqual(Window.Property(lastrow),{}) | String.IsEqual(Window.Property(lastrow),{})] + $EXP[CarouselShown]]</expression>'.format(
        PICK_LIST, APPS_LIST))
    # Where Home's 9900 sends the focus to the carousel: the place last in focus, or none yet where
    # there are no apps (Inicio opens on the first of them)
    lines.append('  <expression name="CarouselTakes">[[String.IsEqual(Window.Property(lastrow),{}) | [String.IsEmpty(Window.Property(lastrow)) + !{}]] + $EXP[CarouselShown]]</expression>'.format(
        PICK_LIST, APPS_THERE))
    lines.append('  <variable name="CarouselPath"><value condition="!{}">{}</value></variable>'.format(
        carousel_hidden, escape(CAROUSEL_PATH)))
    lines.append('  <include name="CarouselList">')
    lines.append('    <!-- Never focused: should anything focus it, Ver ficha takes it. Visible but off screen,')
    lines.append('         as Kodi loads no hidden list. -->')
    lines.append('    <control type="fixedlist" id="{}">'.format(PICK_LIST))
    lines.append('      <left>0</left>')
    lines.append('      <top>-200</top>')
    lines.append('      <width>100</width>')
    lines.append('      <height>100</height>')
    lines.append('      <orientation>horizontal</orientation>')
    lines.append('      <focusposition>0</focusposition>')
    lines.append('      <movement>0</movement>')
    lines.append('      <scrolltime>0</scrolltime>')
    lines.append('      <onfocus>SetFocus({})</onfocus>'.format(PICK_CARD))
    lines.append('      <itemlayout width="100" height="100"/>')
    lines.append('      <focusedlayout width="100" height="100"/>')
    lines.append('      <content target="videos">$VAR[CarouselPath]</content>')
    lines.append('    </control>')
    lines.append('  </include>')
    # Ver ficha: the one control of the carousel that takes the focus (mockup 108). OK opens the
    # pick's page; Left and Right go to the previous and next pick at once, stopping a fade under
    # way, and toggle kodyfin.car.key so the carousel's key animation plays for each press; Down
    # goes to the first row with something (Kodi passes over empty rows by their own Down), Back to
    # the rail, on Inicio; Up nowhere: nothing is above it. It shows only with the carousel (CarouselOn), fading with it, else it
    # showed through behind the rows; hidden, it still takes the focus (Up from the first row, Back,
    # Home's 9900), and its focus puts the carousel back. Without picks, or switched off in Ajustes,
    # it is disabled, and the keys pass over it by its own navigation.
    key = "Window(Home).Property(kodyfin.car.key)"
    lines.append('  <include name="CarouselButton">')
    lines.append('    <control type="button" id="{}">'.format(PICK_CARD))
    for line in ('<left>{}</left>'.format(CONTENT_LEFT), '<top>{}</top>'.format(CAROUSEL_BUTTON_TOP),
                 '<width>auto</width>', '<height>64</height>',
                 '<label>\u2003\u2002$LOCALIZE[31713]</label>',
                 '<font>button</font>', '<textcolor>body</textcolor>', '<focusedcolor>ink</focusedcolor>',
                 '<textoffsetx>26</textoffsetx>', '<aligny>center</aligny>', '<pulseonselect>false</pulseonselect>',
                 # its textures in the mode's look (LookButton in Includes.xml: Claro's in media/light)
                 '<include content="LookButton"><param name="focus" value="buttons/info-focus.png"/>'
                 '<param name="nofocus" value="buttons/info-nofocus.png"/><param name="border" value="60,16,26,16"/>'
                 '</include>',
                 '<visible allowhiddenfocus="true">$EXP[CarouselOn]</visible>',
                 '<enable>$EXP[CarouselShown]</enable>',
                 '<animation effect="fade" start="0" end="100" time="240">Visible</animation>',
                 '<animation effect="fade" start="100" end="0" time="240">Hidden</animation>',
                 '<onfocus>SetProperty(lastrow,{})</onfocus>'.format(PICK_LIST),
                 '<onfocus>SetProperty(kodyfin.home.row,0)</onfocus>',
                 '<onfocus>ClearProperty(kodyfin.carwant,home)</onfocus>',
                 '<onup>noop</onup>',
                 '<ondown>{}</ondown>'.format(ids[0])):
        lines.append('      ' + line)
    for side, step in (("left", -1), ("right", 1)):
        first, second = side[0] + "0", side[0] + "1"
        lines.append('      <on{0} condition="String.IsEqual({1},{2})">SetProperty(kodyfin.car.key,{3},home)</on{0}>'.format(side, key, first, second))
        lines.append('      <on{0} condition="!String.IsEqual({1},{2})">SetProperty(kodyfin.car.key,{2},home)</on{0}>'.format(side, key, first))
        lines.append('      <on{}>ClearProperty(kodyfin.car.fade,home)</on{}>'.format(side, side))
        lines.append('      <on{0}>Control.Move({1},{2})</on{0}>'.format(side, PICK_LIST, step))
    lines.append('      <onback>SetFocus({})</onback>'.format(INICIO_BAR))
    # OK during a fade opens the pick on show, which the fade's end puts back at once
    lines.append('      <onclick>ClearProperty(kodyfin.car.fade,home)</onclick>')
    # The page's skeleton from the pick on show; its plot is fitted to the carousel's two lines, not the page's
    lines += ['      <onclick>{}</onclick>'.format(escape(action)) for action in PICK_OPENING]
    lines.append('      <onclick>{}</onclick>'.format(escape(PICK_PAGE)))
    lines.append('    </control>')
    lines.append('  </include>')
    lines.append("")
    lines.append("  <!-- ===== Inicio: a row with nothing, or not loading yet, or hidden by its switch in Ajustes")
    lines.append("       (kodyfin.hiderow.*), is folded away; InicioFirst names the first row with something,")
    lines.append("       where Back goes. ===== -->")
    for list_id in ids:
        folded = "[Integer.IsEqual(Container({0}).NumItems,0) + !Container({0}).IsUpdating]".format(list_id)
        lines.append('  <expression name="InicioEmpty{}">[{}]</expression>'.format(
            list_id, folded + (" | " + hidden(list_id) if hide[list_id] else "")))
    for k, list_id in enumerate(ids):
        lines.append('  <expression name="InicioFirst{}">[{}]</expression>'.format(
            list_id, " + ".join([shown(list_id)] + [none(i) for i in ids[:k]])))
    lines.append('  <expression name="InicioNothing">[{}]</expression>'.format(" + ".join(none(i) for i in ids)))
    lines.append('  <expression name="InicioBack">[$EXP[CarouselTakes] | {}]</expression>'.format(" | ".join(
        "[String.IsEqual(Window.Property(lastrow),{}) + {}]".format(i, shown(i)) for i in ids)))
    # Up or Down will land somewhere: a row above, or below, that holds or is loading something
    # and is not hidden
    def can_take(i):
        takes = "[Integer.IsGreater(Container({0}).NumItems,0) | Container({0}).IsUpdating]".format(i)
        return "[!{} + {}]".format(hidden(i), takes) if hide[i] else takes
    for k, list_id in enumerate(ids):
        if k:
            lines.append('  <expression name="InicioAbove{}">[{}]</expression>'.format(
                list_id, " | ".join(can_take(i) for i in ids[:k])))
        if k < len(ids) - 1:
            lines.append('  <expression name="InicioBelow{}">[{}]</expression>'.format(
                list_id, " | ".join(can_take(i) for i in ids[k + 1:])))
    for k, spec in enumerate(INICIO):
        conditions = asks(k, spec)
        if conditions:
            lines.append('  <variable name="InicioRow{}"><value condition="{}">{}</value></variable>'.format(
                spec.id, " + ".join(conditions), escape(held_path(spec))))

    # What Timers.xml's inicionear and iniciopreload do, a row a step: a target names the row
    # (InicioNearTarget, InicioPreloadTarget), then each of its values goes over for that row alone
    # (Inicio<timer>Copy<name>), and the preload opens it if it is closed (InicioPreloadOpen raises
    # kodyfin.home.reach). A variable gives SetProperty its property and value, the first that
    # matches, top to bottom; "kodyfin.home.none," when there is nothing to do. The target goes first:
    # Kodi expands an action's $VAR as it runs it. One target property per timer (kodyfin.home.near,
    # kodyfin.home.next): both may act in one frame, and Kodi keeps a condition's value for the rest
    # of the frame, so the second would read the first one's row.
    lines.append("")
    lines.append("  <!-- ===== Inicio's rows load near the focus, or one at a time while nobody presses a key")
    lines.append("       (Timers.xml's inicionear and iniciopreload, whose conditions skin_assets.py writes there) ===== -->")
    targets = {"Near": home("kodyfin.home.near"), "Preload": home("kodyfin.home.next")}
    near_terms, due_terms, near_targets, due_targets, opens = [], [], [], [], []
    copy_values = {(timer, name): [] for timer in targets for name, _ in INICIO_STAMPS}
    for k, spec in enumerate(INICIO):
        want, closed, moved = wanted(spec), opened(k), changed(spec)
        stale = "[{}]".format(" | ".join(moved)) if moved else None
        if stale:
            term = "[{}]".format(" + ".join(want + ([closed] if closed else []) + [near(k), stale]))
            near_terms.append(term)
            near_targets.append((term, spec.id))
        reasons = (["!" + closed] if closed else []) + ([stale] if stale else [])
        if reasons:
            term = "[{}]".format(" + ".join(want + ["[{}]".format(" | ".join(reasons))]))
            due_terms.append(term)
            due_targets.append((term, spec.id))
        if closed:
            opens.append(("String.IsEqual({},{}) + !{}".format(targets["Preload"], spec.id, closed),
                          "kodyfin.home.reach,{}".format(first_reach(k))))
        for held, live in stamps(spec):
            name = held.rsplit(".", 1)[1]
            for timer, target in targets.items():
                copy_values[timer, name].append(("String.IsEqual({},{}) + !String.IsEqual({},{})".format(
                    target, spec.id, home(held), home(live)), "{},$INFO[{}]".format(held, home(live))))

    def variable(name, values, nothing):
        lines.append('  <variable name="{}">'.format(name))
        for condition, value in values:
            lines.append('    <value condition="{}">{}</value>'.format(condition, value))
        lines.append("    <value>{}</value>".format(nothing))
        lines.append("  </variable>")
    variable("InicioNearTarget", near_targets, "none")
    variable("InicioPreloadTarget", due_targets, "none")
    for (timer, name), values in copy_values.items():
        variable("Inicio{}Copy{}".format(timer, name.capitalize()), values, "kodyfin.home.none,")
    variable("InicioPreloadOpen", opens, "kodyfin.home.none,")
    loading = "[{}]".format(" | ".join("Container({}).IsUpdating".format(i) for i in [PICK_LIST] + ids))

    def actions(timer, property_name):
        """A step of one of the timers: the row's id, then its copies (SetProperty's arguments)."""
        return (["{},$VAR[Inicio{}Target]".format(property_name, timer)]
                + ["$VAR[Inicio{}Copy{}]".format(timer, name.capitalize()) for name, _ in INICIO_STAMPS])
    timer_conditions = {"near": "[{}]".format(" | ".join(near_terms)), "due": "[{}]".format(" | ".join(due_terms)),
                        "loading": loading, "near_steps": actions("Near", "kodyfin.home.near"),
                        "preload_steps": actions("Preload", "kodyfin.home.next") + ["$VAR[InicioPreloadOpen]"]}

    lines.append('  <include name="InicioRows">')
    lines.append("    <!-- The rows rise as the focus goes down: by the pitch of each row above the one in focus")
    lines.append("         that holds something. Each row below sits in a group that rises by the pitch of the")
    lines.append("         row before it while that one is folded. One slide per row with a symmetric curve:")
    lines.append("         moving from row k to k+1, Kodi runs k's slide backwards and k+1's forwards at once")
    lines.append("         and adds them, and ease out made the pair overshoot mid-way. -->")
    lines.append('    <control type="group">')
    for j in range(len(INICIO) - 1):
        lines.append("      " + slide.format(pitch[j], "Integer.IsGreater({},{}) + !$EXP[InicioEmpty{}]".format(row, j, ids[j])))
    indent, top = "      ", ROW_LABEL_TOP
    for k, spec in enumerate(INICIO):
        list_id, kind = spec.id, spec.kind
        offset, height, _, movement, layouts = INICIO_KINDS[kind]
        if k:
            lines.append(indent + '<control type="group">')
            indent += "  "
            lines.append(indent + slide.format(pitch[k - 1], "$EXP[InicioEmpty{}]".format(ids[k - 1])))
        path = "$VAR[InicioRow{}]".format(list_id) if asks(k, spec) else held_path(spec)
        out = ['<control type="group">',
               # A row shows only with its items: its title and cards come in together, one fade of
               # 200 ms as the items arrive (and go the same way), never the title first and the cards
               # after it. A fade, not <visible>: Kodi does not process a hidden list, so a path given
               # while it is hidden would never load. Its room opens as it starts loading (the slides on
               # InicioEmpty), so the focus has a place meanwhile and the rows under it move only once.
               '  <animation effect="fade" start="100" end="0" time="200" condition="{}">Conditional</animation>'.format(none(list_id)),
               # FadeAway: out as the rows rise past it, back in a moment after they come down (one-way
               # tweens: a reversible fade played back runs late, and showed this row over the hero)
               '  <include content="FadeAway"><param name="condition" value="Integer.IsGreater({},{})"/></include>'.format(row, k)]
        if kind in ROW_HINTS:
            # Where the ranking comes from (Top 10), how the pick is chosen or why (its reason, mockup
            # 101), who chose Elegidas para ti: beside the title, as at the row's right end it sat on
            # the hero's art (design review). A grouplist cuts what it holds at its edges: 48 px
            # tall, so the title's descenders (the ¿ of ¿No sabes qué ver?, 2.5 px under 40) show
            out += ['  <control type="grouplist">', '    <left>{}</left>'.format(CONTENT_LEFT), '    <top>{}</top>'.format(top),
                    '    <width>1600</width>', '    <height>{}</height>'.format(ROW_TITLE_ROOM), '    <orientation>horizontal</orientation>',
                    '    <itemgap>14</itemgap>', '    <usecontrolcoords>true</usecontrolcoords>',
                    '    <visible>{}</visible>'.format(awake(k, spec)),
                    '    <control type="label">', '      <width>auto</width>', '      <height>40</height>',
                    '      <font>row</font>', '      <textcolor>text</textcolor>',
                    '      <label>{}</label>'.format(escape(spec.title)), '    </control>']
            out += ['    ' + line for line in row_hint(kind, list_id)]
            out += ['  </control>']
        else:
            out += ['  <control type="label">',
                    '    <left>{}</left>'.format(CONTENT_LEFT),
                    '    <top>{}</top>'.format(top),
                    '    <width>1300</width>',
                    '    <height>40</height>',
                    '    <font>row</font>',
                    '    <textcolor>text</textcolor>',
                    '    <label>{}</label>'.format(escape(spec.title)),
                    '    <visible>{}</visible>'.format(awake(k, spec)),
                    '  </control>']
        out += ['  <control type="fixedlist" id="{}">'.format(list_id),
                '    <left>{}</left>'.format(ROW_LIST_LEFT),
                '    <top>{}</top>'.format(top + offset),
                '    <width>{}</width>'.format(ROW_LIST_WIDTH),
                '    <height>{}</height>'.format(height),
                # Asleep away from the focus (INICIO_AWAKE): hidden, it keeps its items, its place
                # and its pictures, takes the focus and loads, and costs nothing a frame
                '    <visible allowhiddenfocus="true">{}</visible>'.format(awake(k, spec)),
                '    <orientation>horizontal</orientation>',
                '    <focusposition>0</focusposition>',
                '    <movement>{}</movement>'.format(movement),
                '    <scrolltime tween="cubic" easing="out">240</scrolltime>',
                '    <onfocus>SetProperty(lastrow,{})</onfocus>'.format(list_id),
                '    <onfocus>SetProperty(kodyfin.home.row,{})</onfocus>'.format(k),
                '    <onfocus condition="!Integer.IsGreaterOrEqual({0},{1})">SetProperty(kodyfin.home.reach,{1})</onfocus>'.format(reach, k)]
        # The row that focus opens (INICIO_AHEAD under it) takes its values with it, so it loads once
        if 0 < k and k + INICIO_AHEAD < len(INICIO):
            out += ['    ' + line for line in copies(INICIO[k + INICIO_AHEAD], "onfocus",
                                                     "!Integer.IsGreaterOrEqual({},{})".format(reach, k))]
        if spec.hide:
            # Hidden, it never takes the focus, though it may still hold what it showed
            out.append('    <enable>!{}</enable>'.format(hidden(list_id)))
        # A row goes back to its first item as the focus leaves it, so every row is entered at
        # its start (the user's choice); only Back from a page returns to the item left. Up from
        # the first row with something reaches Ver ficha, or nothing when the carousel is off
        # (Kodi passes over the empty rows above, and Ver ficha disabled, by their own Up).
        if k:
            out.append('    <onup condition="$EXP[InicioAbove{0}]">SetFocus({0},0,absolute)</onup>'.format(list_id))
            out.append('    <onup>{}</onup>'.format(focus[ids[k - 1]]))
        else:
            out.append('    <onup>{}</onup>'.format(PICK_CARD))
        if k < len(INICIO) - 1:
            # Down also lets the rows further down load: when it passes over rows with nothing
            # to one not loaded yet, Kodi runs each passed row's actions, and the next Down lands
            out.append('    <ondown condition="!Integer.IsGreaterOrEqual({0},{1})">SetProperty(kodyfin.home.reach,{1})</ondown>'.format(reach, k + 1))
            if k + 1 + INICIO_AHEAD < len(INICIO):
                out += ['    ' + line for line in copies(INICIO[k + 1 + INICIO_AHEAD], "ondown",
                                                         "!Integer.IsGreaterOrEqual({},{})".format(reach, k + 1))]
            out.append('    <ondown condition="$EXP[InicioBelow{0}]">SetFocus({0},0,absolute)</ondown>'.format(list_id))
            out.append('    <ondown>{}</ondown>'.format(focus[ids[k + 1]]))
        # Left at a row's first title goes to the rail (Inicio's icon), Right at its last does
        # nothing: no row wraps, as on Netflix (a fixedlist runs onleft and onright only there, and
        # wraps when nothing else is named)
        out.append('    <onleft>{}</onleft>'.format(INICIO_BAR))
        out.append('    <onright>noop</onright>')
        # Back, as on Netflix: to this row's first item and to the first item of the first row
        # with something (Home's 5092 knows which); from there to Ver ficha and the rail. Kodi
        # reads all the conditions before it runs any action, so a row put back at its first item
        # stays there.
        out.append('    <onback condition="$EXP[InicioFirst{0}] + Integer.IsEqual(Container({0}).CurrentItem,1) + $EXP[CarouselShown]">SetFocus({1})</onback>'.format(
            list_id, PICK_CARD))
        out.append('    <onback condition="$EXP[InicioFirst{0}] + Integer.IsEqual(Container({0}).CurrentItem,1) + !$EXP[CarouselShown]">SetFocus({1})</onback>'.format(
            list_id, INICIO_BAR))
        out.append('    <onback condition="!Integer.IsEqual(Container({0}).CurrentItem,1)">SetFocus({0},0,absolute)</onback>'.format(list_id))
        if k:
            out.append('    <onback condition="!$EXP[InicioFirst{}]">SetFocus({})</onback>'.format(list_id, INICIO_TO_FIRST))
        if kind == "apps":
            out += ['    <onclick>{}</onclick>'.format(escape(APPS_OPEN[0])),
                    '    <onclick condition="System.Platform.Android">{}</onclick>'.format(escape(APPS_OPEN[1]))]
        elif kind in ("cards", "videos"):
            out += ['    <onclick condition="{} + {}">{}</onclick>'.format(SERVICE_CARD, SERVICE_IDLE, escape(SERVICE_OPEN[0])),
                    '    <onclick condition="{} + {} + System.Platform.Android">{}</onclick>'.format(
                        SERVICE_CARD, SERVICE_IDLE, escape(SERVICE_OPEN[1])),
                    '    <onclick condition="!{}">{}</onclick>'.format(SERVICE_CARD, escape(INICIO_OPEN[kind]))]
        else:
            condition = ' condition="!String.IsEmpty(ListItem.Property(path))"' if INICIO_OPEN[kind] == TILE_GRID else ""
            if INICIO_OPEN[kind] == ITEM_PAGE:
                # A title of the user's services opens its dialog, the server's its page, its skeleton first
                condition = ' condition="!{}"'.format(OUTSIDE)
                out.append('    <onclick condition="{}">{}</onclick>'.format(OUTSIDE, escape(OUTSIDE_OPEN)))
                out += ['    <onclick{}>{}</onclick>'.format(condition, escape(action)) for action in ITEM_OPENING]
            out.append('    <onclick{}>{}</onclick>'.format(condition, escape(INICIO_OPEN[kind])))
        out += [
                # No fade of its own: the row's group fades its title and cards in together
                '    <include content="{}"><param name="list" value="{}"/></include>'.format(layouts, list_id),
                '    <content target="videos">{}</content>'.format(escape(path)),
                '  </control>',
                '</control>']
        lines += [indent + line for line in out]
        top += pitch[k]
    for _ in INICIO[1:]:
        indent = indent[:-2]
        lines.append(indent + "</control>")
    lines.append("    </control>")
    lines.append("  </include>")

    # Home's 5092 (Back on a row): the first item of the first row with something
    lines.append('  <include name="InicioToFirst">')
    for list_id in ids:
        lines.append('    <onfocus condition="$EXP[InicioFirst{}]">SetFocus({})</onfocus>'.format(list_id, enter(list_id)))
    lines.append("  </include>")

    # Home's 9900: back to the row last in focus if it still has something, else to the first
    # that has; on the first opening nothing has loaded yet, and the first row is loading.
    guard = "String.IsEmpty({})".format(HOME_FOCUS)
    lines.append('  <include name="InicioFocus">')
    lines.append('    <onfocus condition="{} + $EXP[CarouselTakes]">SetFocus({})</onfocus>'.format(guard, PICK_CARD))
    # Kodi's start: the apps' first tile, loaded or loading, straight away (never Ver ficha first)
    lines.append('    <onfocus condition="{} + String.IsEmpty(Window.Property(lastrow)) + {}">SetFocus({},0,absolute)</onfocus>'.format(
        guard, APPS_THERE, APPS_LIST))
    # Opening on the carousel before its picks have loaded (a skin reload; Kodi's start without apps):
    # the first row takes the focus meanwhile, and Timers.xml's carouselfirst gives it to the carousel
    # once they have, unless a key came first
    lines.append('    <onfocus condition="{} + [[String.IsEmpty(Window.Property(lastrow)) + !{}] | String.IsEqual(Window.Property(lastrow),{})] + !$EXP[CarouselShown] + !{}">SetProperty(kodyfin.carwant,1,home)</onfocus>'.format(
        guard, APPS_THERE, PICK_LIST, carousel_hidden))
    for list_id in ids:
        lines.append('    <onfocus condition="{} + String.IsEqual(Window.Property(lastrow),{}) + {}">SetFocus({})</onfocus>'.format(
            guard, list_id, shown(list_id), focus[list_id]))
    for list_id in ids:
        lines.append('    <onfocus condition="{} + !$EXP[InicioBack] + $EXP[InicioFirst{}]">SetFocus({})</onfocus>'.format(
            guard, list_id, focus[list_id]))
    lines.append('    <onfocus condition="{} + $EXP[InicioNothing] + !$EXP[CarouselTakes]">SetFocus({})</onfocus>'.format(guard, focus[ids[0]]))
    lines.append("  </include>")

    # Home's 5091 (the bar's Inicio, and Back on Buscar's bar): Inicio from its start, every row at
    # its first item (Control.Move wraps around a list: back by its position reaches its last item,
    # one more its first). The button then sends the focus on.
    lines.append('  <include name="InicioReset">')
    for list_id in ids:
        lines.append('    <onfocus condition="Integer.IsGreater(Container({0}).CurrentItem,1)">Control.Move({0},-$INFO[Container({0}).CurrentItem])</onfocus>'.format(list_id))
        lines.append('    <onfocus condition="{1} + !Integer.IsEqual(Container({0}).CurrentItem,1)">Control.Move({0},1)</onfocus>'.format(list_id, has(list_id)))
    for k, list_id in enumerate(ids):
        lines.append('    <onfocus condition="$EXP[InicioFirst{0}]">SetProperty(lastrow,{0})</onfocus>'.format(list_id))
        lines.append('    <onfocus condition="$EXP[InicioFirst{}]">SetProperty(kodyfin.home.row,{})</onfocus>'.format(list_id, k))
    lines.append('    <onfocus condition="$EXP[InicioNothing]">SetProperty(lastrow,{})</onfocus>'.format(ids[0]))
    lines.append('    <onfocus condition="$EXP[InicioNothing]">SetProperty(kodyfin.home.row,0)</onfocus>')
    # The carousel, last: back to its first pick; the place Inicio shows where there are no apps (with
    # them, the apps' first tile, the first row with something, takes the focus under the carousel)
    lines.append('    <onfocus condition="Integer.IsGreater(Container({0}).CurrentItem,1)">Control.Move({0},-$INFO[Container({0}).CurrentItem])</onfocus>'.format(PICK_LIST))
    lines.append('    <onfocus condition="{1} + !Integer.IsEqual(Container({0}).CurrentItem,1)">Control.Move({0},1)</onfocus>'.format(PICK_LIST, has(PICK_LIST)))
    lines.append('    <onfocus>ClearProperty(kodyfin.car.fade,home)</onfocus>')
    lines.append('    <onfocus condition="$EXP[CarouselShown] + !{}">SetProperty(lastrow,{})</onfocus>'.format(APPS_THERE, PICK_LIST))
    lines.append('    <onfocus condition="{} + !$EXP[InicioFirst{}]">SetProperty(lastrow,{})</onfocus>'.format(APPS_THERE, APPS_LIST, APPS_LIST))
    lines.append('    <onfocus condition="{} + !$EXP[InicioFirst{}]">SetProperty(kodyfin.home.row,0)</onfocus>'.format(APPS_THERE, APPS_LIST))
    lines.append('    <onfocus condition="!{} + !$EXP[CarouselShown] + !{}">SetProperty(kodyfin.carwant,1,home)</onfocus>'.format(APPS_THERE, carousel_hidden))
    lines.append("  </include>")
    return timer_conditions


# A quiet line beside a row's title (Top 10: where its ranking comes from; the pick: how it is chosen,
# or Gemini's reason for the pick on show; Elegidas para ti and the themed rows: who chose them)
ROW_HINTS = {"top10": "$LOCALIZE[31018]", "reasons": "$LOCALIZE[31671]", "themed": "$LOCALIZE[31671]",
             "videos": "$LOCALIZE[{}]".format(YOUTUBE_NOTE)}


def quiet_hint(label, visible=None):
    return (['<control type="label">', '  <top>14</top>', '  <width>auto</width>', '  <height>26</height>',
             '  <font>hint</font>', '  <textcolor>quiet</textcolor>', '  <label>{}</label>'.format(label)]
            + (['  <visible>{}</visible>'.format(visible)] if visible else []) + ['</control>'])


def sparkle(size, top, colour, visible=None):
    return (['<control type="image">', '  <top>{}</top>'.format(top), '  <width>{}</width>'.format(size),
             '  <height>{}</height>'.format(size), '  <texture colordiffuse="{}">icons/spark.png</texture>'.format(colour)]
            + (['  <visible>{}</visible>'.format(visible)] if visible else []) + ['</control>'])


def row_hint(kind, list_id=None):
    """The controls after a row's title in its grouplist (ROW_HINTS). A themed row's title is its first
    item's, so its note waits for it: alone, while the row loads, it would read as a title."""
    if kind == "themed":
        named = "!String.IsEmpty(Container({}).ListItemAbsolute(0).Property(rowtitle))".format(list_id)
        return sparkle(16, 19, "quiet", named) + quiet_hint(ROW_HINTS[kind], named)
    if kind == "reasons":  # "con Gemini" after a quiet sparkle (mockups 100 and 119)
        return sparkle(16, 19, "quiet") + quiet_hint(ROW_HINTS[kind])
    return quiet_hint(ROW_HINTS[kind])
PICK_PAGE = ITEM_PAGE.replace("ListItem.", "Container({}).ListItem.".format(PICK_LIST))
PICK_OPENING = [action.replace("ListItem.", "Container({}).ListItem.".format(PICK_LIST)) for action in ITEM_OPENING
                if "open.plot" not in action] + ["ClearProperty(kodyfin.open.plot,home)"]
# Ver ficha's place on the carousel (mockup 108)
CAROUSEL_BUTTON_TOP = 412
def build_rows():
    """1080i/Rows.xml: the hero's values for every row, and Inicio's rows.

    Kodi takes no container id from a property, so the hero (the focused item of the row in
    Window.Property(lastrow)) has one value per row. A tile's hero (a genre or a library) is
    what it holds: its name, count and newest titles, and the art of one of them.
    """
    from xml.sax.saxutils import escape
    lastrow = "Window.Property(lastrow)"

    def row(list_id):
        item = "Container({}).ListItem.".format(list_id)
        return {"art": item + "Art(fanart)", "logo": item + "Art(clearlogo)",
                "title": item + "Label", "rating": item + "Property(rating)", "meta": item + "Property(meta)",
                "plot": item + "Property(plot)", "size": item + "Property(titlesize)",
                "upcoming": item + "Property(upcoming)", "upcomingref": item + "Property(upcomingref)",
                "where": item + "Property(where)", "whereref": item + "Property(whereref)",
                "wherelogo": item + "Property(logo)",
                "loading": "Container({0}).IsUpdating + String.IsEmpty(Container({0}).ListItem.Label)".format(list_id),
                "key": item + "FileNameAndPath"}

    # (condition, fields), first match first. The conditions exclude each other, so the
    # expressions can join them with "or". Seguir viendo's is the one shown when no other is (the
    # apps, first, have a hero only without the carousel: their name and what OK does).
    first = next(spec.id for spec in INICIO if spec.kind == "cards")
    others = [spec.id for spec in INICIO if spec.id != first]
    cases = [("String.IsEqual({},{})".format(lastrow, i), row(i)) for i in others]
    cases.append((" + ".join("!String.IsEqual({},{})".format(lastrow, i) for i in others), row(first)))

    lines = ['<?xml version="1.0" encoding="UTF-8"?>',
             "<!-- Written by tools/skin_assets.py rows. Kodi takes no container id from a property, so",
             "     what depends on the row in focus names every row: the hero's values (the focused item of",
             "     the row in Window.Property(lastrow), Home.xml) and Inicio's rows, with their ids, places",
             "     and paths. Change the numbers in skin_assets.py, not here. -->",
             "<includes>"]

    def variable(name, field, wrap="$INFO[{}]"):
        lines.append('  <variable name="{}">'.format(name))
        for condition, fields in cases:
            value = wrap.format(fields[field]) if fields[field] else ""
            lines.append('    <value condition="{}">{}</value>'.format(condition, escape(value)))
        lines.append("  </variable>")

    def expression(name, term):
        parts = ["[{} + {}]".format(condition, term(fields)) for condition, fields in cases if term(fields)]
        lines.append('  <expression name="{}">[{}]</expression>'.format(name, " | ".join(parts)))

    lines.append("  <!-- ===== Hero ===== -->")
    variable("HeroArt", "art")
    variable("HeroLogo", "logo")
    variable("HeroTitle", "title")
    variable("HeroRating", "rating")
    variable("HeroMeta", "meta")
    variable("HeroPlot", "plot")
    # Próximamente (mockup 85): a series the user follows says when its next episode comes, in the
    # plot's first line
    variable("HeroUpcoming", "upcoming")
    variable("HeroUpcomingRef", "upcomingref")
    # A title of the user's services (kodyfin.outside): where to watch it after its service's logo, and
    # JustWatch's credit, in the same line
    variable("HeroWhere", "where")
    variable("HeroWhereRef", "whereref")
    variable("HeroWhereLogo", "wherelogo")
    expression("HeroHasLogo", lambda f: f["logo"] and "!String.IsEmpty({})".format(f["logo"]))
    expression("HeroHasUpcoming", lambda f: "!String.IsEmpty({})".format(f["upcoming"]))
    expression("HeroHasWhere", lambda f: "!String.IsEmpty({})".format(f["where"]))
    expression("HeroHasRating", lambda f: f["rating"] and "!String.IsEmpty({})".format(f["rating"]))
    for size, word in (("l", "Large"), ("m", "Medium"), ("s", "Small")):
        expression("HeroTitle" + word, lambda f, size=size: "String.IsEqual({},{})".format(f["size"], size))
    expression("HeroLoading", lambda f: f["loading"])
    # The hero's text waits for steady focus (spec: Motion, Hero change): it hides the frame the title
    # in focus changes (HeroStale: not the one Timers.xml's herosync copied last, kodyfin.hero.key)
    # and fades in rising 12 px once the timer copies it, half a second at most later. One comparison
    # a frame: the row's own (the others' cases are the hero's own conditions, read anyway)
    variable("HeroKey", "key")
    stale_terms = ["[{} + !String.IsEqual({},Window(Home).Property(kodyfin.hero.key))]".format(condition, fields["key"])
                   for condition, fields in cases]
    lines.append('  <expression name="HeroStale">[{}]</expression>'.format(" | ".join(stale_terms)))
    # Seguir viendo's progress under the hero: when the hero shows its item
    lines.append('  <expression name="HeroIsContinue">[{}]</expression>'.format(cases[-1][0]))
    # A genre or library tile: the hero says what OK opens (mockup 27), one line lower when the
    # tile's newest take two lines (plotlines)
    lines.append('  <expression name="HeroIsTile">[{}]</expression>'.format(" | ".join(
        "[String.IsEqual({0},{1}) + !String.IsEmpty(Container({1}).ListItem.Label)]".format(lastrow, i)
        for i in TILE_ROWS)))
    lines.append('  <expression name="HeroTileTwoLines">[{}]</expression>'.format(" | ".join(
        "[String.IsEqual({0},{1}) + String.IsEqual(Container({1}).ListItem.Property(plotlines),2)]".format(lastrow, i)
        for i in TILE_ROWS)))
    conditions = inicio(lines)
    conditions["hero_stale"] = "[{}]".format(" | ".join(stale_terms))
    lines.append("</includes>")
    path = SKIN / "1080i" / "Rows.xml"
    path.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    print("rows written to", path.relative_to(REPO))
    write_inicio_timers(conditions)


# Inicio's carousel moves on by itself (Timers.xml's carousel): with Ver ficha or the apps under it
# focused, the picks loaded and no fade under way, outside a dialog or the screensaver
CAROUSEL_COUNTS = ("Window.IsActive(home) + [Control.HasFocus({}) | Control.HasFocus({})] + "
                   "Integer.IsGreater(Container({}).NumItems,1) + "
                   "String.IsEmpty(Window(Home).Property(kodyfin.car.fade)) + !System.HasActiveModalDialog + "
                   "!System.ScreenSaverActive").format(PICK_CARD, APPS_LIST, PICK_LIST)
# The apps under the carousel have something, or are loading it: Inicio from its start (the remote's
# Home, Kodi's start, the reset after hours) puts the focus on their first tile, not on Ver ficha (the
# user's choice, 1 December 2026); a list that loads can take the focus
APPS_THERE = "[Integer.IsGreater(Container({0}).NumItems,0) | Container({0}).IsUpdating]".format(APPS_LIST)
# How long a pick stays before the next fades in (the user's 15 s, 1 December 2026; 8 before)
CAROUSEL_SECONDS = 15
# Not while the carousel fades, nor in the second before a fade is due (CAROUSEL_SECONDS on the pick,
# a second more since the last key), so a row never starts loading as a fade starts; the fade itself
# waits for a row that is loading
CAROUSEL_FADE_DUE = ("Skin.TimerIsRunning(carousel) + Integer.IsGreaterOrEqual(Skin.TimerElapsedSecs(carousel),{}) + "
                     "System.IdleTime({})").format(CAROUSEL_SECONDS - 1, CAROUSEL_SECONDS)


def write_inicio_timers(conditions):
    """Timers.xml's part between TIMERS_BEGIN and TIMERS_END: iniciopreload, inicionear and the
    carousel, with Rows.xml's conditions written out (Timers.xml takes no $EXP). Kodi reads them every
    half second, never every frame."""
    calm = ("Window.IsActive(home) + System.IdleTime(1) + !System.HasActiveModalDialog + !System.ScreenSaverActive + "
            "String.IsEmpty(Window(Home).Property(kodyfin.car.fade)) + ![{}] + !{}".format(CAROUSEL_FADE_DUE, conditions["loading"]))
    start = "{} + {}".format(calm, conditions["due"])
    act = "Integer.IsGreaterOrEqual(Skin.TimerElapsedSecs(iniciopreload),1) + " + calm
    preload_steps = ["SetProperty({},home)".format(step) for step in conditions["preload_steps"]]
    near_steps = ["SetProperty({},home)".format(step) for step in conditions["near_steps"]]
    near = "Window.IsActive(home) + !System.HasActiveModalDialog + " + conditions["near"]
    lines = [TIMERS_BEGIN,
             "  <!-- Inicio's rows (Rows.xml, spec: Performance): a row loads as the focus comes near it, or one",
             "       at a time while nobody presses a key. A row's path carries copies of what reloads it",
             "       (kodyfin.held.<list id>.*), and these copy the new values over, a row a step: its id",
             "       (kodyfin.home.near or kodyfin.home.next: Rows.xml's Inicio*Target), then each value",
             "       (Inicio*Copy*), then, if it is closed, its opening (InicioPreloadOpen raises",
             "       kodyfin.home.reach), all in one batch, so it loads once. Their long conditions are",
             "       written out here, as Timers.xml takes no $EXP, and Kodi reads timers every half second",
             "       (CApplication::ProcessSlow): they cost nothing to the frames. iniciopreload: a second",
             "       after the last key, nothing on Inicio loading and no fade of the carousel under way or",
             "       due, it waits a second more and takes the first row to open or to load again; any key",
             "       stops the count, and a row it opens loads alone. inicionear: at once for the rows near",
             "       the focus (the row above it to four under it), a row as it starts and one as it stops. -->",
             "  <timer>",
             "    <name>iniciopreload</name>",
             "    <description>Open Inicio's next row, or let a row load its new values, while nobody presses a key</description>",
             '    <start reset="true">{}</start>'.format(start),
             "    <stop>![{}] | Integer.IsGreaterOrEqual(Skin.TimerElapsedSecs(iniciopreload),1)</stop>".format(start),
             ]
    lines += ['    <onstop condition="{}">{}</onstop>'.format(act, step) for step in preload_steps]
    lines += ["  </timer>",
              "  <timer>",
              "    <name>inicionear</name>",
              "    <description>Let the rows near the focus load their new values at once</description>",
              "    <start>{}</start>".format(near)]
    lines += ["    <onstart>{}</onstart>".format(step) for step in near_steps]
    lines += ["    <stop>true</stop>"]
    lines += ["    <onstop>{}</onstop>".format(step) for step in near_steps]
    lines += ["  </timer>",
              "  <!-- The rows further under the focus (Rows.xml, INICIO_AWAKE_RESTING): awake for three seconds",
              "       once the keys have rested a second, so their cards' pictures are made before a walk",
              "       reaches them (Kodi frees Inicio's pictures as it leaves), then asleep again, keeping them",
              "       (hiding frees nothing); once more after the next key. kodyfin.home.ahead: 1 while they",
              "       are awake, 2 once done. A walk's frames work out the rows near the focus only. -->",
              "  <timer>",
              "    <name>inicioahead</name>",
              "    <description>Wake the rows further under the focus a moment while the keys rest</description>",
              '    <start reset="true">Window.IsActive(home) + System.IdleTime(1) + String.IsEmpty(Window(Home).Property(kodyfin.home.ahead))</start>',
              "    <onstart>SetProperty(kodyfin.home.ahead,1,home)</onstart>",
              "    <stop>!Window.IsActive(home) | !System.IdleTime(1) | Integer.IsGreaterOrEqual(Skin.TimerElapsedSecs(inicioahead),3)</stop>",
              "    <onstop>SetProperty(kodyfin.home.ahead,2,home)</onstop>",
              "  </timer>",
              "  <timer>",
              "    <name>inicioaheadagain</name>",
              "    <description>Let the next rest wake them again once a key came</description>",
              "    <start>!System.IdleTime(1) + String.IsEqual(Window(Home).Property(kodyfin.home.ahead),2)</start>",
              "    <onstart>ClearProperty(kodyfin.home.ahead,home)</onstart>",
              "    <stop>true</stop>",
              "  </timer>",
              "  <!-- The hero's text (Home.xml, Rows.xml's HeroStale): the title in focus copied, so its text",
              "       fades in once the focus has stayed, at most half a second after it came (Kodi reads timers",
              "       every half second), and fast moves along a row never flash it -->",
              "  <timer>",
              "    <name>herosync</name>",
              "    <description>Let the hero's text come once the focus stays on a title</description>",
              "    <start>Window.IsActive(home) + {}</start>".format(conditions["hero_stale"]),
              '    <onstart>SetProperty(kodyfin.hero.key,"$VAR[HeroKey]",home)</onstart>',
              "    <stop>true</stop>",
              '    <onstop>SetProperty(kodyfin.hero.key,"$VAR[HeroKey]",home)</onstop>',
              "  </timer>",
              "  <!-- Inicio's carousel (mockup 108, CarouselIncludes.xml): with the focus on Ver ficha, 8 s on",
              "       the same pick and {} s since the last key, the".format(CAROUSEL_SECONDS + 1),
              "       next pick fades in (kodyfin.car.fade, 600 ms); a second later the list moves on under it and",
              "       the fade ends. Leaving the carousel, a dialog or the screensaver stops the count; Left and",
              "       Right clear a fade under way, so the move never comes twice. The user's choice: the one",
              "       thing on Inicio that moves by itself. Not while a row loads: the fade waits for it, so a",
              "       row's arrival never halts it midway. -->",
              "  <timer>",
              "    <name>carousel</name>",
              "    <description>Fade the carousel's next pick in after {} s with no key</description>".format(CAROUSEL_SECONDS),
              '    <start reset="true">{}</start>'.format(CAROUSEL_COUNTS),
              "    <stop>![{}] | [Integer.IsGreaterOrEqual(Skin.TimerElapsedSecs(carousel),{}) + System.IdleTime({}) + !{}]</stop>".format(
                  CAROUSEL_COUNTS, CAROUSEL_SECONDS, CAROUSEL_SECONDS + 1, conditions["loading"]),
              '    <onstop condition="{}">SetProperty(kodyfin.car.fade,1,home)</onstop>'.format(CAROUSEL_COUNTS),
              "  </timer>",
              TIMERS_END]
    timers = SKIN / "1080i" / "Timers.xml"
    text = timers.read_text(encoding="utf-8")
    begin, end = text.index(TIMERS_BEGIN), text.index(TIMERS_END) + len(TIMERS_END)
    timers.write_text(text[:begin] + "\n".join(lines) + text[end:], encoding="utf-8", newline="\n")
    print("Inicio's timers written to", timers.relative_to(REPO))


# ----- the apps row (boards L21 to L28; AppsIncludes.xml) ----------------------------------

# A tile: 320x180, Android TV's own banner size (the apps' banners show 1:1), radius 16 (the user found
# board L25's 208x117 small on the TV: "casi el tamaño del botón de Ver ficha"). It lies on the
# carousel's art, so what it draws stays dark in every mode (dark.surface, dark.line)
APP_TILE, APP_RADIUS = (320, 180), 16
APP_SURFACE, APP_LINE = (0x15, 0x17, 0x1C), (0x2E, 0x32, 0x3B)
# Ajustes' Aplicaciones (board L23) draws its own tiles, 176x99 (half the companion's banners, so they
# show at their exact scale), radius 9: their mask, surface and Añadir app's dashed line drawn at that size
AJUSTES_TILE, AJUSTES_RADIUS = (176, 99), 9
# The Play Store's own tile, where no listing gave its banner: the board's gradient (150deg, #2b3139 to
# #1b1f25), its line, the play triangle's outline and its name, centred together
PLAY_STORE_TILE = [(0, "#2b3139"), (1, "#1b1f25")]
PLAY_TRIANGLE = "M6 3.8v16.4L20 12z"
# ÚLTIMA's mark: the way back (board L27)
LAST_ARROW = "M9 14L4 9l5-5M4 9h11a5 5 0 0 1 0 10h-3"
# Mover's arrows beside the tile that moves (board L22): white discs of 52 with a dark chevron
MOVE_DISC, MOVE_CHEVRON = 52, 26
MOVE_CHEVRONS = {"left": "M15 5l-7 7 7 7", "right": "M9 5l7 7-7 7"}


def tile_texture(fill, w, h, r, line, line_color):
    """A rounded tile: an RGB fill inside a line of line px, the shape in the alpha (a colour pasted
    through a mask onto clear black would keep a dark rim on a light page)."""
    rgb = np.asarray(fill.convert("RGB"), np.float32)
    outer = np.asarray(rounded_mask(w, h, r), np.float32) / 255
    inner = np.asarray(rounded_mask(w, h, r - line, inset=line), np.float32) / 255
    ring = np.clip(outer - inner, 0, 1)[..., None]
    rgb = rgb * (1 - ring) + np.array(line_color, np.float32) * ring
    tile = Image.fromarray(rgb.round().astype(np.uint8), "RGB").convert("RGBA")
    tile.putalpha(rounded_mask(w, h, r))
    return tile


def build_apps():
    from PIL import ImageFont
    w, h = APP_TILE
    save(white(rounded_mask(w, h, APP_RADIUS)), "masks/app.png")
    # An app with only an icon: the surface inside its line, the icon and the name over it (the skin)
    save(tile_texture(Image.new("RGB", (w, h), APP_SURFACE), w, h, APP_RADIUS, 1.5, APP_LINE), "apps/surface.png")
    # The Play Store's tile: the glyph 46 px and the name in Inter SemiBold 30, 14 px apart
    tile = tile_texture(linear_gradient(w * SS, h * SS, 150, PLAY_STORE_TILE).resize((w, h), Image.LANCZOS),
                        w, h, APP_RADIUS, 1.5, APP_LINE)
    font = ImageFont.truetype(str(FONTS / "Inter-SemiBold.ttf"), 30 * SS)
    label = "Play Store"
    glyph_size, gap = 46, 14
    text_w = font.getlength(label) / SS
    left = (w - (glyph_size + gap + text_w)) / 2
    glyph = path_icon(glyph_size, PLAY_TRIANGLE, 1.9)
    tile.alpha_composite(tinted(glyph, TEXT_INK), (round(left), (h - glyph_size) // 2))
    ink = Image.new("L", (w * SS, h * SS), 0)
    ascent, descent = font.getmetrics()
    ImageDraw.Draw(ink).text(((left + glyph_size + gap) * SS, (h * SS - (ascent + descent)) / 2 + SS), label,
                             font=font, fill=255)
    words = Image.new("RGBA", (w, h), TEXT_INK + (0,))
    words.putalpha(downsample(ink, (w, h)))
    tile.alpha_composite(words)
    save(tile, "apps/playstore.png")
    # Ajustes' tiles (L23): their mask and surface, and Añadir app's dashed line with nothing inside
    # and its plus, at their own size
    w, h = AJUSTES_TILE
    save(white(rounded_mask(w, h, AJUSTES_RADIUS)), "masks/app-small.png")
    save(tile_texture(Image.new("RGB", (w, h), APP_SURFACE), w, h, AJUSTES_RADIUS, 1.5, APP_LINE), "apps/surface-small.png")
    dashes = Image.new("L", (w * SS, h * SS), 0)
    draw = ImageDraw.Draw(dashes)
    r, inset, dash, gap, line = AJUSTES_RADIUS * SS, 1.5 * SS, 7 * SS, 5 * SS, 1.5 * SS
    left, top, right, bottom = inset, inset, w * SS - inset, h * SS - inset
    straight = [((left + r, top), (right - r, top)), ((right, top + r), (right, bottom - r)),
                ((right - r, bottom), (left + r, bottom)), ((left, bottom - r), (left, top + r))]
    for (x0, y0), (x1, y1) in straight:
        length = math.hypot(x1 - x0, y1 - y0)
        at = 0.0
        while at < length:
            end = min(at + dash, length)
            draw.line([(x0 + (x1 - x0) * at / length, y0 + (y1 - y0) * at / length),
                       (x0 + (x1 - x0) * end / length, y0 + (y1 - y0) * end / length)], fill=255, width=round(line))
            at += dash + gap
    for cx, cy, start in ((left + r, top + r, 180), (right - r, top + r, 270), (right - r, bottom - r, 0),
                          (left + r, bottom - r, 90)):
        draw.arc([cx - r, cy - r, cx + r, cy + r], start, start + 90, fill=255, width=round(line))
    save(white(downsample(dashes, (w, h))), "apps/add.png")
    save(path_icon(40, "M12 5v14M5 12h14", 1.8), "apps/plus.png")
    # ÚLTIMA's way back, 16 px, a 3 px line as the board draws it
    save(path_icon(16, LAST_ARROW, 3), "apps/last.png")
    # Mover's arrows: the disc white, the chevron in the ink, each whole in its own pixels
    disc = rounded_mask(MOVE_DISC, MOVE_DISC, MOVE_DISC / 2)
    for side, d in MOVE_CHEVRONS.items():
        chevron = path_icon(MOVE_CHEVRON, d, 2.6)
        face = Image.new("RGBA", (MOVE_DISC, MOVE_DISC), TEXT_INK + (255,))
        face.alpha_composite(tinted(chevron, INK), ((MOVE_DISC - MOVE_CHEVRON) // 2, (MOVE_DISC - MOVE_CHEVRON) // 2))
        face.putalpha(disc)
        save(face, "apps/move-{}.png".format(side))
    print("apps' textures written")


# ----- player (mockups 07 to 09 and 17) ----------------------------------------------------

def bezier(p0, p1, p2, p3, steps=16):
    """Points along a cubic Bézier, for the icons whose SVG paths curve."""
    points = []
    for i in range(steps + 1):
        t = i / steps
        a, b, c, d = (1 - t) ** 3, 3 * (1 - t) ** 2 * t, 3 * (1 - t) * t ** 2, t ** 3
        points.append((a * p0[0] + b * p1[0] + c * p2[0] + d * p3[0], a * p0[1] + b * p1[1] + c * p2[1] + d * p3[1]))
    return points


def svg_arc(x0, y0, x1, y1, r):
    """("arc", ...) for SVG's "a r r 0 0 1" between two points on a vertical chord, bulging right."""
    half = abs(y1 - y0) / 2
    cx, cy = x0 - math.sqrt(r * r - half * half), (y0 + y1) / 2
    angle = math.degrees(math.atan2(half, x0 - cx))
    return ("arc", cx, cy, r, -angle, angle)


def disc(cx, cy, r, steps=24):
    return [(cx + r * math.cos(2 * math.pi * k / steps), cy + r * math.sin(2 * math.pi * k / steps))
            for k in range(steps)]


def rounded_box(x, y, w, h, r, steps=6):
    """Polygon of a filled rectangle with rounded corners."""
    points = []
    for cx, cy, start in ((x + w - r, y + r, -90), (x + w - r, y + h - r, 0), (x + r, y + h - r, 90), (x + r, y + r, 180)):
        for k in range(steps + 1):
            angle = math.radians(start + 90 * k / steps)
            points.append((cx + r * math.cos(angle), cy + r * math.sin(angle)))
    return points


# The OSD's icons in the mockups' 24-unit SVG: (strokes, stroke width, fills)
OSD_ICONS = {
    # Transport (mockup 07): 28 px chevrons, a 26 px pause; play shows while paused
    "back": ([("line", [(12, 6), (6, 12), (12, 18)]), ("line", [(19, 6), (13, 12), (19, 18)])], 2, []),
    "forward": ([("line", [(5, 6), (11, 12), (5, 18)]), ("line", [(12, 6), (18, 12), (12, 18)])], 2, []),
    "pause": ([], 2, [rounded_box(6, 5, 4, 14, 1.2), rounded_box(14, 5, 4, 14, 1.2)]),
    "play": ([], 2, [[(8, 5), (8, 19), (19, 12)]]),
    # Pills
    "audio": ([svg_arc(15.5, 9, 15.5, 15, 4), svg_arc(18, 6.5, 18, 17.5, 7.5)], 1.8,
              [[(4, 9.5), (4, 14.5), (7.5, 14.5), (12, 18.5), (12, 5.5), (7.5, 9.5)]]),
    "subtitles": ([("rect", 3, 5, 18, 14, 2.5), ("line", [(7, 11), (11, 11)]), ("line", [(13, 11), (17, 11)]),
                   ("line", [(7, 15), (13, 15)])], 1.8, []),
    "cast": ([("circle", 9, 9, 3.2),
              ("line", bezier((3.5, 19), (4.1, 15.8), (6.3, 14), (9, 14))
               + bezier((9, 14), (11.7, 14), (13.9, 15.8), (14.5, 19))[1:]),
              ("circle", 16.5, 8, 2.6), ("line", bezier((16.5, 13), (18.7, 13), (20.3, 14.4), (20.8, 17)))], 1.8, []),
    "info": ([("circle", 12, 12, 9), ("line", [(12, 11), (12, 16.5)])], 1.8, [disc(12, 7.6, 1.1)]),
    "next": ([], 1.8, [[(6, 5.5), (6, 18.5), (15, 12)], rounded_box(16.5, 5.5, 2.5, 13, 1)]),
    # Capítulos (mockup 126): a list; Episodios (mockup 125): two stills, one over the other
    "chapters": ([("line", [(4, 6), (7, 6)]), ("line", [(4, 12), (7, 12)]), ("line", [(4, 18), (7, 18)]),
                  ("line", [(10, 6), (20, 6)]), ("line", [(10, 12), (20, 12)]), ("line", [(10, 18), (20, 18)])],
                 1.8, []),
    "episodes": ([("rect", 3, 4.5, 18, 6, 1.5), ("rect", 3, 13.5, 18, 6, 1.5)], 1.8, []),
    # The episode playing, in the Episodios panel: three bars, as a level meter
    "playing": ([], 2, [rounded_box(4.5, 10.5, 4, 10.5, 1.5), rounded_box(10, 3.5, 4, 17.5, 1.5),
                        rounded_box(15.5, 13.5, 4, 7.5, 1.5)]),
    # Saltar intro (26 px) and the check of the track in use (panels)
    "skip": ([("line", [(5, 6), (11, 12), (5, 18)]), ("line", [(12, 6), (18, 12), (12, 18)])], 2.2, []),
    "check": ([("line", [(5, 12.5), (9.5, 17), (19, 7.5)])], 2.4, []),
    # Buscar subtítulos (mockups 93 to 95): the panel's row and Buscar por nombre
    "search": ([("circle", 10.5, 10.5, 6.5), ("line", [(15.5, 15.5), (20, 20)])], 2, []),
    # The volume (mockup 97): the speaker with its waves is "audio"; muted, the speaker and a cross
    "mute": ([("line", [(15.5, 9.5), (20.5, 14.5)]), ("line", [(20.5, 9.5), (15.5, 14.5)])], 1.8,
             [[(4, 9.5), (4, 14.5), (7.5, 14.5), (12, 18.5), (12, 5.5), (7.5, 9.5)]]),
}
OSD_ICON_SIZES = {"back": 28, "forward": 28, "pause": 26, "play": 26, "skip": 26}
PILLS = ("subtitles", "cast", "info", "chapters", "episodes", "next")  # Audio y subtítulos wears the subtitles icon
# Pill (mockup 07): 56 tall, round ends, the icon at 20 and the label at 56. 9-slice with
# border="56,0,28,0": the left border holds the round end and the icon, so Kodi never stretches it.
PILL_W, PILL_H, PILL_LEFT = 92, 56, 56


def build_player():
    """The OSD's textures in media/osd: icons, pills with their icon, transport circles, the
    seek bar's knob, the top band and the side panels' shadow."""
    def osd_icon(name, size=24, color=None):
        strokes, width, fills = OSD_ICONS[name]
        glyph = icon(size, strokes, width=width, fills=fills)
        if color:
            tinted = Image.new("RGBA", glyph.size, color + (255,))
            tinted.putalpha(glyph.getchannel("A"))
            return tinted
        return glyph

    for name in OSD_ICONS:
        save(osd_icon(name, OSD_ICON_SIZES.get(name, 24)), "osd/icons/{}.png".format(name))

    # Pills: white with a dark icon when focused, rgba(244,245,247,.10) with a #E6E8EC icon otherwise.
    # Colours are baked in, since icon and fill differ.
    for name in PILLS:
        for state, fill, ink in (("focus", (0xF4, 0xF5, 0xF7, 255), (0x0A, 0x0B, 0x0E)),
                                 ("nofocus", (0xF4, 0xF5, 0xF7, 26), (0xE6, 0xE8, 0xEC))):
            pill = Image.new("RGBA", (PILL_W, PILL_H), (0, 0, 0, 0))
            pill.paste(Image.new("RGBA", (PILL_W, PILL_H), fill), (0, 0), rounded_mask(PILL_W, PILL_H, PILL_H // 2))
            pill.alpha_composite(osd_icon(name, 24, ink), (20, (PILL_H - 24) // 2))
            save(pill, "osd/pill-{}-{}.png".format(name, state))

    # Transport buttons: 64 px circles, coloured by the skin (white focused, 10 or 16 % white otherwise)
    save(white(rounded_mask(64, 64, 32)), "osd/circle64.png")

    # Saltar intro (mockup 07): a 64 px white pill with the skip icon at 24 and, focused, a 4 px
    # ring of rgba(244,245,247,.25) around it, so 72 tall. 9-slice border="68,0,36,0": the left
    # border holds the ring, the round end and the icon; the label starts at 68.
    ring, h, w = 4, 64, 68 + 8 + 36
    for state, fill, ink, halo in (("focus", (0xF4, 0xF5, 0xF7, 255), (0x0A, 0x0B, 0x0E), 64),
                                   ("nofocus", (0xF4, 0xF5, 0xF7, 26), (0xE6, 0xE8, 0xEC), 0)):
        skip = Image.new("RGBA", (w, h + 2 * ring), (0, 0, 0, 0))
        if halo:
            skip.paste(Image.new("RGBA", skip.size, (0xF4, 0xF5, 0xF7, halo)), (0, 0),
                       rounded_mask(w, h + 2 * ring, h // 2 + ring))
        body = Image.new("RGBA", (w - 2 * ring, h), (0, 0, 0, 0))
        body.paste(Image.new("RGBA", body.size, fill), (0, 0), rounded_mask(w - 2 * ring, h, h // 2))
        body.alpha_composite(osd_icon("skip", 26, ink), (24, (h - 26) // 2))
        if halo:  # the pill covers the ring's inside instead of adding to it
            inner = Image.new("RGBA", skip.size, (0, 0, 0, 0))
            inner.paste(body, (ring, ring))
            mask = Image.new("L", skip.size, 0)
            mask.paste(rounded_mask(w - 2 * ring, h, h // 2), (ring, ring))
            skip.paste(inner, (0, 0), mask)
        else:
            skip.alpha_composite(body, (ring, ring))
        save(skip, "osd/skip-{}.png".format(state))

    # Seek bar knob (mockup 07): 18 px, white, "0 2px 8px rgba(0,0,0,.5)", centred in 40x40. When
    # the bar has focus (the OSD opens on it) the knob grows to 24 px inside a 4 px ring of
    # rgba(244,245,247,.25), as the focused white button of mockup 07, centred in 48x48.
    # Drawn by a slider as its nib; the slider's bar is a clear strip as tall, so Kodi scales neither.
    def disc_mask(size, diameter, dy=0.0):
        mask = Image.new("L", (size * SS, size * SS), 0)
        low, high = (size - diameter) / 2, (size + diameter) / 2
        ImageDraw.Draw(mask).ellipse([low * SS, (low + dy) * SS, high * SS - 1, (high + dy) * SS - 1], fill=255)
        return downsample(mask, (size, size))

    for name, size, knob, ring in (("knob", 40, 18, 0), ("knob-focus", 48, 24, 4)):
        shade = disc_mask(size, knob + 2 * ring, dy=2).point(lambda a: int(a * 0.5))
        layer = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        layer.putalpha(shade.filter(ImageFilter.GaussianBlur(4)))
        if ring:
            halo = Image.new("RGBA", (size, size), (0xF4, 0xF5, 0xF7, 0))
            halo.putalpha(disc_mask(size, knob + 2 * ring).point(lambda a: int(a * 0.25)))
            layer.alpha_composite(halo)
        face = Image.new("RGBA", (size, size), (0xF4, 0xF5, 0xF7, 255))
        face.putalpha(disc_mask(size, knob))
        layer.alpha_composite(face)
        save(layer, "osd/{}.png".format(name))
        save(Image.new("RGBA", (8, size), (0, 0, 0, 0)), "osd/clear{}.png".format(size))

    # The seek bar's chapter ticks (mockup 65): 2x12 px, coloured by the skin; the ranges control
    # takes the same texture, clear, as its background, so it neither scales nor shifts the tick
    save(white(rounded_mask(2, 12, 1)), "osd/tick.png")
    # A switch's track in the Audio y subtítulos panel (mockup 71): 64x36 since the player's panels
    # grew (56x32 on the board), round ends
    save(white(rounded_mask(64, 36, 18)), "osd/switch.png")
    # The pause screen (mockup 70): over the frame dimmed by half, the left darker where the text
    # sits, rgba(5,6,8) .60 to .45 at 55 % and clear at 1300 px
    save(gradient_strip([(0, 0.6), (0.55, 0.45), (1, 0)], 256, vertical=False, color=(5, 6, 8)),
         "scrims/pause-left.png")

    # Top band (mockup 07): rgba(5,6,8,.78) fading out over 280 px
    save(gradient_strip([(0, 0.78), (1, 0)], 256, vertical=True, color=(5, 6, 8)), "osd/scrim-top.png")
    # Side panels (mockups 08, 09 and 17): "-30px 0 80px rgba(0,0,0,.5)" left of the panel,
    # 130 px wide up to its edge: half the alpha at the shadow box's edge, 30 px inside.
    width = 130
    xs = np.arange(width) + 0.5 - (width - 30)
    alpha = 0.5 * 0.5 * (1 + np.vectorize(math.erf)(xs / (40 * math.sqrt(2))))
    strip = np.zeros((1, width, 4), np.uint8)
    strip[0, :, 3] = (alpha * 255).round().astype(np.uint8)
    save(Image.fromarray(strip, "RGBA"), "osd/panel-shadow.png")
    print("player textures written to", MEDIA / "osd")


# ----- person page (mockup 06) ------------------------------------------------------------

# Filter pills: 44 px tall with radius 22, in a 52 px Kodi button that leaves 4 px around the
# pill for the focus ring. The left border holds what comes before the label: the pill's
# padding, then the accent dot (Disponible) or the Leer más icon.
PILL_BOX, PILL_INSET, PILL_R = 52, 4, 22
PERSON_PILLS = {"plain": 28, "dot": 44, "more": 58}  # kind -> left border (the label's start)


def pill_texture(kind, filled, ring):
    """One state of a filter pill: outlined or filled (the filter on show), with or without the
    4 px focus ring around it. Colours are baked in, since the dot and icon differ from the fill."""
    left = PERSON_PILLS[kind]
    w, h = left + 8 + 28, PILL_BOX
    image = Image.new("RGBA", (w, h), (0, 0, 0, 0))

    def layer(mask, colour):
        image.alpha_composite(Image.composite(Image.new("RGBA", (w, h), colour),
                                              Image.new("RGBA", (w, h), (0, 0, 0, 0)), mask))

    pill = rounded_mask(w, h, PILL_R, inset=PILL_INSET)
    if filled and ring:  # white pill and white ring: one shape, so no seam shows between them
        layer(rounded_mask(w, h, PILL_R + PILL_INSET), (0xF4, 0xF5, 0xF7, 255))
        ring = False
    elif filled:
        layer(pill, (0xF4, 0xF5, 0xF7, 255))
    elif ring:
        layer(pill, (0xF4, 0xF5, 0xF7, 26))  # a focused pill that is not the filter on show: 10 % white
    else:
        inner = rounded_mask(w, h, PILL_R - 1.5, inset=PILL_INSET + 1.5)
        line = np.clip(np.asarray(pill, np.int16) - np.asarray(inner, np.int16), 0, 255).astype(np.uint8)
        layer(Image.fromarray(line, "L"), (0x2E, 0x32, 0x3B, 255))
    if ring:
        outer = np.asarray(rounded_mask(w, h, PILL_R + PILL_INSET), np.int16)
        band = np.clip(outer - np.asarray(pill, np.int16), 0, 255).astype(np.uint8)
        layer(Image.fromarray(band, "L"), (0xF4, 0xF5, 0xF7, 255))
    if kind == "dot":
        dot = Image.new("L", (w * SS, h * SS), 0)
        ImageDraw.Draw(dot).ellipse([24 * SS, 21 * SS, 34 * SS - 1, 31 * SS - 1], fill=255)
        layer(downsample(dot, (w, h)), (0x5E, 0xE6, 0xB8, 255))
    if kind == "more":
        strokes, width, fills = ACTION_ICONS["more"]
        glyph = icon(24, strokes, width=width, fills=fills)
        ink = (0x0A, 0x0B, 0x0E) if filled else (0xF4, 0xF5, 0xF7) if ring else (0xC9, 0xCC, 0xD3)
        tinted = Image.new("RGBA", (24, 24), ink + (255,))
        tinted.putalpha(glyph.getchannel("A"))
        image.alpha_composite(tinted, (22, 14))
    return image


def build_person():
    """The person page's textures: the photo's mask, the filter pills in their four states
    (pills/<kind>[-on][-focus].png) and the page's glow."""
    save(white(rounded_mask(200, 300, 16)), "masks/photo.png")
    for kind in PERSON_PILLS:
        for filled in (False, True) if kind != "more" else (False,):  # Leer más is never "on"
            for ring in (False, True):
                name = kind + ("-on" if filled else "") + ("-focus" if ring else "")
                save(pill_texture(kind, filled, ring), f"pills/{name}.png")
    # The mockup's background: radial-gradient(circle at 20% 16%, rgba(110,128,170,.22), transparent
    # 40%) over radial-gradient(circle at 92% 4%, rgba(200,150,120,.10), transparent 30%), whose
    # radii are those shares of the distance to the farthest corner. A quarter size, stretched.
    w, h, scale = 480, 270, 4
    ys, xs = np.mgrid[0:h, 0:w].astype(np.float64)
    xs, ys = (xs + 0.5) * scale, (ys + 0.5) * scale

    def glow(cx, cy, share, alpha):
        reach = share * max(np.hypot(corner_x - cx, corner_y - cy) for corner_x in (0, 1920) for corner_y in (0, 1080))
        return np.clip(1 - np.hypot(xs - cx, ys - cy) / reach, 0, 1) * alpha

    top_a, top_c = glow(0.20 * 1920, 0.16 * 1080, 0.40, 0.22), np.array([110, 128, 170], np.float64)
    low_a, low_c = glow(0.92 * 1920, 0.04 * 1080, 0.30, 0.10), np.array([200, 150, 120], np.float64)
    alpha = top_a + low_a * (1 - top_a)
    colour = (top_c * top_a[..., None] + low_c * (low_a * (1 - top_a))[..., None]) / np.maximum(alpha, 1e-6)[..., None]
    rgba = np.dstack([colour, alpha * 255]).round().clip(0, 255).astype(np.uint8)
    save(Image.fromarray(rgba, "RGBA"), "backgrounds/person.png")
    print("person page textures written to", MEDIA)


# ----- TMDb's logo (Acerca de) ------------------------------------------------------------

# TMDb's approved logo (https://www.themoviedb.org/about/logos-attribution), the short blue one,
# shown where its terms ask for the attribution. Kodi draws no SVG, so it is rendered once, at the
# size the Acerca de dialog shows it, by a headless Edge or Chrome: not part of the default steps.
TMDB_LOGO = ("https://www.themoviedb.org/assets/2/v4/logos/v2/"
             "blue_short-8e7b30f73a4020692ccca9c88bafe5dcb6f8a62a4c6bc55cd9ba82bb2cd95f6c.svg")
TMDB_LOGO_SIZE = (246, 32)  # the SVG is 273.42 x 35.52


def build_tmdb_logo():
    import shutil
    import subprocess
    browsers = [shutil.which(name) for name in ("msedge", "chrome", "google-chrome", "chromium")]
    browsers += [r"C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe",
                 r"C:\Program Files\Microsoft\Edge\Application\msedge.exe"]
    browser = next((path for path in browsers if path and Path(path).exists()), None)
    if not browser:
        sys.exit("tmdb: no Edge or Chrome to render the logo with")
    work = REPO / "build" / "tmdb-logo"
    work.mkdir(parents=True, exist_ok=True)
    request = urllib.request.Request(TMDB_LOGO, headers={"User-Agent": "kodyfin-dev"})
    with urllib.request.urlopen(request, timeout=60) as response:
        (work / "logo.svg").write_bytes(response.read())
    w, h = TMDB_LOGO_SIZE
    # A headless browser draws its own background, so the logo is drawn on black and on white,
    # and each pixel's alpha is what tells the two apart (difference matting).
    shots = []
    for name, ground in (("black", "#000"), ("white", "#fff")):
        page = work / "logo-{}.html".format(name)
        page.write_text('<!doctype html><html><body style="margin:0;background:{}">'
                        '<img src="logo.svg" style="display:block;width:{}px;height:{}px"></body></html>'
                        .format(ground, w, h), encoding="utf-8")
        shot = work / "shot-{}.png".format(name)
        subprocess.run([browser, "--headless=new", "--disable-gpu", "--hide-scrollbars",
                        "--force-device-scale-factor=1", "--window-size={},{}".format(w, h),
                        "--screenshot={}".format(shot), page.as_uri()], check=True, capture_output=True, timeout=120)
        shots.append(np.asarray(Image.open(shot).convert("RGB").crop((0, 0, w, h)), np.float64))
    on_black, on_white = shots
    alpha = np.clip(1 - (on_white - on_black).mean(axis=2) / 255.0, 0, 1)
    colour = np.where(alpha[..., None] > 0, on_black / np.maximum(alpha, 1e-6)[..., None], 0)
    rgba = np.dstack([colour.clip(0, 255), alpha * 255]).round().astype(np.uint8)
    save(Image.fromarray(rgba, "RGBA"), "logos/tmdb.png")
    print("TMDb logo written to", MEDIA / "logos" / "tmdb.png")


# ----- library grid (mockups 30 to 32) -----------------------------------------------------------

# The bar of pills over the grid: 44 px tall with radius 22, in a 52 px Kodi button that leaves
# 4 px around the pill for the focus ring (as the person page's filters). Icons sit in the
# texture's fixed borders, which Kodi never stretches: the left one holds the padding (20) and a
# leading icon with its 10 px gap, the right one the chevron of a pill that opens a panel.
# kind: (left border, right border, leading icon, chevron, states)
GRID_PILLS = {
    "plain": (28, 28, None, False, ("off", "on")),      # 4K, Sin ver while off, Películas, Series
    "check": (54, 28, "check", False, ("on",)),          # Sin ver while on
    "sort": (56, 52, "sort", True, ("off",)),            # Ordenar: Título
    "genre": (28, 52, None, True, ("off", "on")),        # Género, Género: Comedia
    "clear": (52, 28, "clear", False, ("quiet",)),       # Quitar filtros
}
# The mockups' SVG paths in their 24-unit box: (strokes, stroke width, size in px)
GRID_ICONS = {
    "sort": ([("line", [(8, 4), (8, 20)]), ("line", [(4.5, 7.5), (8, 4), (11.5, 7.5)]),
              ("line", [(16, 20), (16, 4)]), ("line", [(12.5, 16.5), (16, 20), (19.5, 16.5)])], 1.8, 22),
    "check": ([("line", [(5, 12.5), (9.5, 17), (19, 7.5)])], 2.4, 20),
    "chevron": ([("line", [(6, 9), (12, 15), (18, 9)])], 2, 18),
    "clear": ([("line", [(6, 6), (18, 18)]), ("line", [(18, 6), (6, 18)])], 2, 18),
}
GRID_PILL_BOX, GRID_PILL_INSET, GRID_PILL_R = 52, 4, 22
WHITE, INK, BODY, QUIET, LINE = (0xF4, 0xF5, 0xF7), (0x0A, 0x0B, 0x0E), (0xC9, 0xCC, 0xD3), (0x8A, 0x8F, 0x99), \
    (0x2E, 0x32, 0x3B)


def grid_pill(kind, state, ring):
    """One state of a pill: off (outlined), on (white), quiet (no outline), with or without the
    4 px focus ring; a focused pill that is not on is 10 % white. Colours are baked in."""
    left, right, lead, chevron, _ = GRID_PILLS[kind]
    w, h = left + 8 + right, GRID_PILL_BOX
    image = Image.new("RGBA", (w, h), (0, 0, 0, 0))

    def layer(mask, colour, alpha=255):
        image.alpha_composite(Image.composite(Image.new("RGBA", (w, h), colour + (alpha,)),
                                              Image.new("RGBA", (w, h), (0, 0, 0, 0)), mask))

    pill = rounded_mask(w, h, GRID_PILL_R, inset=GRID_PILL_INSET)
    outer = rounded_mask(w, h, GRID_PILL_R + GRID_PILL_INSET)
    if state == "on" and ring:  # the white pill and its ring as one shape: no seam between them
        layer(outer, WHITE)
    elif state == "on":
        layer(pill, WHITE)
    elif ring:
        layer(pill, WHITE, 26)
    elif state == "off":
        inner = rounded_mask(w, h, GRID_PILL_R - 1.5, inset=GRID_PILL_INSET + 1.5)
        line = np.clip(np.asarray(pill, np.int16) - np.asarray(inner, np.int16), 0, 255).astype(np.uint8)
        layer(Image.fromarray(line, "L"), LINE)
    if ring and state != "on":
        band = np.clip(np.asarray(outer, np.int16) - np.asarray(pill, np.int16), 0, 255).astype(np.uint8)
        layer(Image.fromarray(band, "L"), WHITE)
    ink = INK if state == "on" else WHITE if ring else QUIET if state == "quiet" else BODY

    def glyph(name, x):
        strokes, width, size = GRID_ICONS[name]
        shape = icon(size, strokes, width=width)
        tinted = Image.new("RGBA", shape.size, ink + (255,))
        tinted.putalpha(shape.getchannel("A"))
        image.alpha_composite(tinted, (x, (h - size) // 2))

    if lead:
        glyph(lead, GRID_PILL_INSET + 20)
    if chevron:
        glyph("chevron", w - GRID_PILL_INSET - 20 - GRID_ICONS["chevron"][2])
    return image


def build_grid():
    """The library grid's textures (media/grid): its pills in their states
    (<kind>-<state>[-focus].png), the letters' focus pill and the Género panel's scrollbar."""
    for kind, (_, _, _, _, states) in GRID_PILLS.items():
        for state in states:
            for ring in (False, True):
                save(grid_pill(kind, state, ring), "grid/{}-{}{}.png".format(kind, state, "-focus" if ring else ""))
    # Letters (mockup 30): 44x30 with radius 8, coloured by the skin; the scrollbar: 6 px, radius 3
    save(white(rounded_mask(28, 28, 8)), "grid/r8.png")
    save(white(rounded_mask(6, 16, 3)), "grid/bar.png")
    print("grid textures written to", MEDIA / "grid")


# ----- Mi lista (mockups 34, 36 and 37) ----------------------------------------------------

# The empty list's heart (mockup 36): 72 px, a 1.2 line in the icon's 24 units
EMPTY_HEART = 72
# Its glow: radial-gradient(circle at 18% 0%, rgba(110,128,170,.14), transparent 38%), the circle
# reaching 38 % of the way to the farthest corner
MYLIST_GLOW = {"centre": (0.18 * 1920, 0.0), "share": 0.38, "color": (110, 128, 170), "alpha": 0.14}


# A full row's round buttons (mockup 37): 64 px, the icon 26 px in the middle
ROUND_BUTTON, ROUND_ICON = 64, 26
PAGE_ICONS = ("play", "restart", "trailer", "versions", "seen", "series", "more", "heart", "heartfull")


def round_button(glyph_spec, focused, ink=None):
    """A round page button: white with a dark icon when focused; at rest the ground at 40 % inside
    a 1.5 px line, the icon in the body colour (ink: another colour at rest)."""
    strokes, width, fills = glyph_spec
    size = ROUND_BUTTON
    base = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    disc = rounded_mask(size, size, size / 2)
    base.paste(Image.new("RGBA", (size, size), (0xF4, 0xF5, 0xF7, 255) if focused else (10, 11, 14, 102)),
               (0, 0), disc)
    if not focused:
        inner = rounded_mask(size, size, size / 2 - 1.5, inset=1.5)
        ring = Image.fromarray(np.clip(np.asarray(disc, np.int16) - np.asarray(inner, np.int16), 0, 255)
                               .astype(np.uint8), "L")
        base.alpha_composite(Image.composite(Image.new("RGBA", (size, size), (0x2E, 0x32, 0x3B, 255)),
                                             Image.new("RGBA", (size, size), (0, 0, 0, 0)), ring))
    glyph = icon(ROUND_ICON, strokes, width=width, fills=fills)
    tinted = Image.new("RGBA", (ROUND_ICON, ROUND_ICON), (INK if focused else ink or BODY_INK) + (255,))
    tinted.putalpha(glyph.getchannel("A"))
    offset = (size - ROUND_ICON) // 2
    base.alpha_composite(tinted, (offset, offset))
    return base


def build_mylist():
    """Mi lista's textures: the hearts of the item pages' button and of the item menu (mockup 37),
    the round buttons of a full row (mockup 37), the empty list's large heart and its glow
    (mockup 36)."""
    for name, ink in (("heart", None), ("heartfull", TEXT_INK)):  # in the list, the heart is white
        strokes, width, fills = ACTION_ICONS[name]
        save(icon(24, strokes, width=width, fills=fills), "icons/action-{}.png".format(name))
        for focused in (True, False):
            save(page_button(ACTION_ICONS[name], focused, ink),
                 "buttons/{}-{}.png".format(name, PAGE_BUTTON_STATES[focused]))
    for name in PAGE_ICONS:
        for focused in (True, False):
            save(round_button(ACTION_ICONS[name], focused, TEXT_INK if name == "heartfull" else None),
                 "buttons/round-{}-{}.png".format(name, PAGE_BUTTON_STATES[focused]))
    save(icon(EMPTY_HEART, ICONS["heart"], width=1.2), "icons/heart-large.png")
    # A quarter of the screen's size, stretched by Kodi, as the person page's glow
    w, h, scale = 480, 270, 4
    ys, xs = np.mgrid[0:h, 0:w].astype(np.float64)
    xs, ys = (xs + 0.5) * scale, (ys + 0.5) * scale
    cx, cy = MYLIST_GLOW["centre"]
    reach = MYLIST_GLOW["share"] * max(np.hypot(x - cx, y - cy) for x in (0, 1920) for y in (0, 1080))
    alpha = np.clip(1 - np.hypot(xs - cx, ys - cy) / reach, 0, 1) * MYLIST_GLOW["alpha"]
    rgba = np.zeros((h, w, 4), np.uint8)
    rgba[..., :3] = MYLIST_GLOW["color"]
    rgba[..., 3] = (alpha * 255).round().astype(np.uint8)
    save(Image.fromarray(rgba, "RGBA"), "backgrounds/mylist.png")
    print("Mi lista textures written to", MEDIA)


# ----- Mi lista para todo: where a title is (L31, L32, Mis servicios) ---------------------------

# Kodyfin's mark (MiListaTodo.dc.html's .src): a chip 32 high, at least as wide, K. in white, centred, 7 px
# either side, on the dark ground with a faint edge; its dot is a layer of its own (-dot), white, which the
# skin tints with the accent. The services wear their official logos (TMDb's, each provider's logo_path:
# kodyfin.providers), cut by masks/logo.png to the chip's corners (a quarter of its side, as the board's 8
# of 32) with the same faint edge on top (sources/edge-<size>.png), at each size they are drawn: Mi lista's
# and the person page's posters (32), the hero's line (34), the dialog of a title from elsewhere (30) and
# Mis servicios' rows (44). Fixed colours, as everything on artwork: the same in every mode.
# (key, text, font, size at 32 px, fill RGBA, edge RGBA or None, edge width at 32 px)
SOURCE_DARK, SOURCE_DARK_EDGE = (10, 11, 14, 255), (244, 245, 247, 77)
SOURCE_MARKS = (
    ("kodyfin", "K.", "archivo", 16, SOURCE_DARK, SOURCE_DARK_EDGE, 1.5),
)
# Drawn at twice the 32 px a card shows it (SourceMark: a 48x32 box, keep), so the GUI only ever halves it,
# with the focus's 1.06 zoom too (the user on the TV, 1 December 2026: the marks "un poco borrosos")
SOURCE_SIZES = ((64, "", 16),)
SOURCE_PAD = 7
LOGO_SIZES = (30, 32, 34, 44)
LOGO_EDGE = 1.5  # px, at every size


def source_font(name, size):
    """Inter ExtraBold (made here from the variable font: the skin bundles no 800) or the display font."""
    from io import BytesIO
    from PIL import ImageFont
    if name == "archivo":
        return ImageFont.truetype(str(FONTS / "Archivo-ExpandedExtraBold.ttf"), size)
    data = BytesIO()
    instancer.instantiateVariableFont(TTFont(fetch("inter", FONT_SOURCES["inter"][0])),
                                      {"opsz": 14, "wght": 800}).save(data)
    return ImageFont.truetype(BytesIO(data.getvalue()), size)


def source_mark(key, text, font_name, size32, fill, edge, edge32, height, radius):
    """(chip, dot or None) of one mark at one height: RGBA images of the same size. Each layer is a
    mask drawn 8 times larger and brought down alone, then laid in its colour: no fringe where a
    transparent pixel's colour would bleed."""
    scale = height / 32.0
    font = source_font(font_name, round(size32 * scale) * SS)
    ink = text.rstrip(".")
    advance = font.getlength(text) / SS
    width = max(height, math.ceil(advance + 2 * SOURCE_PAD * scale))
    big_w, big_h = width * SS, height * SS

    def layer(mask, colour):
        alpha = np.asarray(downsample(mask, (width, height)), np.float32) / 255 * colour[3] / 255
        image = Image.new("RGBA", (width, height), colour[:3] + (0,))
        image.putalpha(Image.fromarray((alpha * 255).round().astype(np.uint8), "L"))
        return image

    shape = Image.new("L", (big_w, big_h), 0)
    ImageDraw.Draw(shape).rounded_rectangle([0, 0, big_w - 1, big_h - 1], radius=radius * SS, fill=255)
    chip = layer(shape, fill)
    if edge:
        line = edge32 * scale * SS
        ring = shape.copy()
        ImageDraw.Draw(ring).rounded_rectangle([line, line, big_w - 1 - line, big_h - 1 - line],
                                               radius=max(0, radius * SS - line), fill=0)
        chip = Image.alpha_composite(chip, layer(ring, edge))
    # Capitals centred as CSS centres Inter's (line-height 1): the cap height's middle on the chip's
    cap = font.getbbox("H", anchor="ls")
    baseline = big_h / 2 + (cap[3] - cap[1]) / 2
    left = (big_w - font.getlength(text)) / 2
    ink_mask = Image.new("L", (big_w, big_h), 0)
    ImageDraw.Draw(ink_mask).text((left, baseline), ink, font=font, fill=255, anchor="ls")
    dot = None
    if text.endswith("."):
        mark = Image.new("L", (big_w, big_h), 0)
        ImageDraw.Draw(mark).text((left + font.getlength(ink), baseline), ".", font=font, fill=255, anchor="ls")
        dot = layer(mark, (255, 255, 255, 255))
    chip = Image.alpha_composite(chip, layer(ink_mask, (255, 255, 255, 255)))
    return chip, dot


def build_sources():
    """media/sources and masks/logo.png: Kodyfin's mark, and the mask and edge of the services' logos
    (Mi lista para todo, L31 and L32; Mis servicios)."""
    for key, text, font_name, size32, fill, edge, edge32 in SOURCE_MARKS:
        for height, suffix, radius in SOURCE_SIZES:
            chip, dot = source_mark(key, text, font_name, size32, fill, edge, edge32, height, radius)
            save(chip, "sources/{}{}.png".format(key, suffix))
            if dot is not None:
                save(dot, "sources/{}-dot{}.png".format(key, suffix))
    # The mask Kodi scales to each logo (30 to 44 px): a rounded square, its corner a quarter of its side, at
    # 64 px so the GUI's bilinear sampling (no mipmaps) about halves it, where 128 px skipped texels at the corners
    save(white(rounded_mask(64, 64, 16)), "masks/logo.png")
    for size in LOGO_SIZES:
        radius = size / 4.0
        big = size * SS
        outer = Image.new("L", (big, big), 0)
        ImageDraw.Draw(outer).rounded_rectangle([0, 0, big - 1, big - 1], radius=radius * SS, fill=255)
        line = LOGO_EDGE * SS
        ImageDraw.Draw(outer).rounded_rectangle([line, line, big - 1 - line, big - 1 - line],
                                                radius=max(0, radius * SS - line), fill=0)
        alpha = np.asarray(downsample(outer, (size, size)), np.float32) / 255 * SOURCE_DARK_EDGE[3] / 255
        edge = Image.new("RGBA", (size, size), SOURCE_DARK_EDGE[:3] + (0,))
        edge.putalpha(Image.fromarray((alpha * 255).round().astype(np.uint8), "L"))
        save(edge, "sources/edge-{}.png".format(size))
    for stale in ("netflix", "prime", "disney", "other"):
        for suffix in ("", "-30", "-26"):
            old = MEDIA / "sources" / "{}{}.png".format(stale, suffix)
            if old.exists():
                old.unlink()
    print("where-a-title-is marks written to", MEDIA / "sources")


# ----- discovery (mockups 83 to 87) ---------------------------------------------------------

# Próximamente (mockups 84 and 85): the calendar, 24 px before the line that says when the next
# episode comes
CALENDAR = [("rect", 3.5, 5, 17, 15.5, 2.5), ("line", [(3.5, 10), (20.5, 10)]), ("line", [(8, 3), (8, 7)]),
            ("line", [(16, 3), (16, 7)])]


# ----- the AI's picks (mockups 100 to 104) ---------------------------------------------------

# The sparkle, a four-pointed star, filled: the boards' path in 24 units
SPARK = "M12 2.5c.7 4.9 3.1 7.3 8 8-4.9.7-7.3 3.1-8 8-.7-4.9-3.1-7.3-8-8 4.9-.7 7.3-3.1 8-8z"


def build_ai():
    """icons/spark.png, white, 28 px: Kodi scales it to 16 (Elegidas para ti's note), 18 (the pick's
    reason), 24 (Preguntar and Pregúntale a la IA) and 28 (Buscar's key), tinted by colordiffuse."""
    star = [point for line in svg_polylines(SPARK) for point in line]
    save(icon(28, [], fills=[star]), "icons/spark.png")
    print("AI icons written to", MEDIA)


def build_recap():
    """Ponme al día and ¿Qué me he perdido? (mockups 115 to 118): the sparkle on Ponme al día's page
    button, labelled and round (mockup 115), and in the item menu; on the offer at playback, Saltar
    intro's 72 px button (mockup 117, border="72,0,40,0"); and on the OSD's pill (mockup 118)."""
    star = [point for line in svg_polylines(SPARK) for point in line]
    spec = ([], 2, [star])
    save(icon(24, [], fills=[star]), "icons/action-recap.png")
    for focused in (True, False):
        state = PAGE_BUTTON_STATES[focused]
        save(page_button(spec, focused), "buttons/recap-{}.png".format(state))
        save(round_button(spec, focused), "buttons/round-recap-{}.png".format(state))
    for state, fill, ink in (("focus", (0xF4, 0xF5, 0xF7, 255), (0x0A, 0x0B, 0x0E)),
                             ("nofocus", (0xF4, 0xF5, 0xF7, 26), (0xE6, 0xE8, 0xEC))):
        pill = Image.new("RGBA", (PILL_W, PILL_H), (0, 0, 0, 0))
        pill.paste(Image.new("RGBA", (PILL_W, PILL_H), fill), (0, 0), rounded_mask(PILL_W, PILL_H, PILL_H // 2))
        pill.alpha_composite(tinted_icon(spec, 24, ink), (20, (PILL_H - 24) // 2))
        save(pill, "osd/pill-spark-{}.png".format(state))
    size = (120, 80)
    for state in ("focus", "nofocus"):
        if state == "focus":
            image, colour = ringed(size, (0, 0, 120, 80), 40, (4, 4, 112, 72), 36), SKIP_INK
        else:
            image = pill_layer(size, (4, 4, 112, 72), 36, SKIP_INK, 140)
            image.alpha_composite(pill_layer(size, (4, 4, 112, 72), 36, SKIP_TEXT, 140, outline=1.5))
            colour = SKIP_TEXT
        image.alpha_composite(tinted_icon(spec, 26, colour), (31, 27))
        save(image, "osd/recap72-{}.png".format(state))
    print("recap textures written to", MEDIA)


# ----- notifications (DialogNotification.xml) -------------------------------------------------

# Kodi's toast names an icon for each kind it has: DefaultIconInfo.png, DefaultIconWarning.png and
# DefaultIconError.png from the skin's media (Python's NOTIFICATION_INFO, WARNING and ERROR, the
# JSON-RPC's info, warning and error, and a toast with no icon, as info), or an add-on's own icon
# path. Ours are tiles of the toast's 48 px place, rounded as the mask an add-on's icon is cut
# with, so every toast leads with a tile: the kind's line icon (the mockups' 24 units, a 1.8 line,
# 28 px) on its tint: info grey, warning amber, error red, outside the accent (progress,
# availability and "new" only). Kodi names the file, whatever the mode, and the toast follows the
# mode, so each colour is a middle tone that holds 3:1 both on Oscuro's and Negro's dark toast and on
# Claro's white one.
NOTIFY_SIZE, NOTIFY_RADIUS, NOTIFY_GLYPH = 48, 12, 28
INFO_INK, WARNING_INK, ERROR_INK = (0x7C, 0x82, 0x8D), (0xA8, 0x75, 0x0A), (0xDE, 0x4E, 0x46)
TRIANGLE = "M10.29 3.86 1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z"


def notify_kinds():
    """{kind: (strokes, fills, ink, the tint's alpha 0..255)}"""
    return {
        "Info": ([("circle", 12, 12, 9), ("line", [(12, 11), (12, 16.5)])], [disc(12, 7.6, 1.1)], INFO_INK, 41),
        "Warning": ([("line", points) for points in svg_polylines(TRIANGLE)] + [("line", [(12, 9.5), (12, 13.5)])],
                    [disc(12, 17, 1.1)], WARNING_INK, 41),
        "Error": ([("circle", 12, 12, 9), ("line", [(15, 9), (9, 15)]), ("line", [(9, 9), (15, 15)])], [], ERROR_INK, 41),
    }


def build_notifications():
    """The toast's icons for Kodi's kinds (media/DefaultIcon*.png) and the mask that cuts an
    add-on's icon to the same rounded tile (masks/notification.png)."""
    size, offset = NOTIFY_SIZE, (NOTIFY_SIZE - NOTIFY_GLYPH) // 2
    for kind, (strokes, fills, ink, tint) in notify_kinds().items():
        tile = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        tile.paste(Image.new("RGBA", (size, size), ink + (tint,)), (0, 0), rounded_mask(size, size, NOTIFY_RADIUS))
        glyph = tinted(icon(NOTIFY_GLYPH, strokes, width=1.8, fills=fills), ink)
        tile.alpha_composite(glyph, (offset, offset))
        save(tile, "DefaultIcon{}.png".format(kind))
    save(white(rounded_mask(size, size, NOTIFY_RADIUS)), "masks/notification.png")
    print("notification icons written to", MEDIA)


# Inicio's carousel (mockup 108): the scrims over its backdrop, darker on the left for the text (a little
# darker than the board, as real backdrops are brighter than its gradient), at
# the top behind the bar and the clock, and into the ground at its foot, where Seguir viendo starts
def eased(alpha, length, start, end, count=97):
    """Stops along a strip `length` px long: alpha(x), x in px, sampled where a smoothstep needs them (no
    slope where it starts or ends: no line there). start and end: where the curve runs, flat beyond."""
    stops = []
    for i in range(count):
        x = length * i / (count - 1)
        t = min(1.0, max(0.0, (x - start) / float(end - start)))
        stops.append((i / (count - 1), alpha(t * t * (3 - 2 * t))))
    return stops


# Inicio's art into the page (the user on the TV, 2 December 2026: "sigo viendo el corte abrupto en el
# fanart del carrusel, me gustaría más difuminado para no ver esa línea tan recta"): straight ramps with
# kinks read as a line on the Frame's backlight zones. Long smoothsteps instead, each at least as dark
# as before over the text (x up to 1100) and the rows' titles, at most 2 % of the ground at the art's far
# edge. The carousel's left: 0.94 to x 90, then down to nothing at x 2090 (its steepest 0.00070 a px,
# against 0.00104 with kinks at 576, 998, 1382 and 1632); its top, 0.6 to nothing over 200 px; its foot,
# from y 300 to the ground at 900 (was 560 to 900).
CAROUSEL_LEFT = eased(lambda e: 0.94 * (1 - e), 1920, 90, 2090)
CAROUSEL_TOP = eased(lambda e: 0.6 * (1 - e), 200, 0, 200)
CAROUSEL_BOTTOM_TOP = 300  # the foot's scrim from here to 900 (CarouselIncludes.xml)
CAROUSEL_BOTTOM = eased(lambda e: e, 600, 0, 600)
# The hero's picture (1400x820 at 520,0; masks/hero.png): from its left edge (x 520) to nothing at x 2040,
# 1.8 % at its right edge (its steepest 0.00099 a px, against 0.00129 with a kink at 761); at its foot from
# y 220 to the ground at 740, whole below (was 400 to 820), never lighter than before under the rows
INICIO_HERO_LEFT = (eased(lambda e: 1 - e, 1520, 0, 1520), 0, 1520)
INICIO_HERO_BOTTOM = (eased(lambda e: e, 600, 0, 520), 220, 600)


def scrim_profile(stops, length, start, span):
    """A scrim's alpha at each pixel centre of a picture `length` long, the scrim stretched over its pixels
    [start, start + span) as the skin draws it, nothing elsewhere."""
    t = (np.arange(length) + 0.5 - start) / span
    alpha = np.interp(t, [p for p, _ in stops], [a for _, a in stops])
    alpha[(t < 0) | (t > 1)] = 0.0
    return alpha


def fade_mask(size, horizontal, vertical, scale=4):
    """A diffuse mask of a picture `size` drawn (w, h) that fades it into the page as its scrims did: the
    picture's alpha is what the scrims let through, (1 - a) for each, multiplied. horizontal and vertical:
    [(stops, start, span)] along each axis. At a quarter of the size: Kodi stretches it smooth."""
    w, h = size
    across = np.ones(w)
    for stops, start, span in horizontal:
        across *= 1 - scrim_profile(stops, w, start, span)
    down = np.ones(h)
    for stops, start, span in vertical:
        down *= 1 - scrim_profile(stops, h, start, span)
    alpha = np.outer(down, across)
    alpha = alpha.reshape(h // scale, scale, w // scale, scale).mean(axis=(1, 3))
    return white(Image.fromarray((alpha * 255).round().astype(np.uint8), "L"))


def build_inicio():
    """Inicio's hero fades into the page in its picture's own alpha (a diffuse mask, scalediffuse false):
    from the left and at its foot (masks/hero.png, 1400x820 at 520,0). Those were scrims of the ground
    over the picture, which faded with it as the carousel and the hero took turns (Kodi fades a group
    control by control), and the picture's straight edges showed through, a frame across Inicio (the
    user, 1 December 2026: "dibuja un marco raro en toda la app, al fondo"). A picture that fades into
    the page itself has no edge to show, and over the ground it looks as its scrims made it. The
    carousel keeps its scrims (CarouselIncludes.xml): they stay whole while its pictures fade under them,
    which also keeps the picks' crossfade exact, where two pictures each fading into the page add up in
    between (masks/carousel-foot.png, the carousel's foot in its pictures, did so for a day)."""
    save(fade_mask((1400, 820), [INICIO_HERO_LEFT], [INICIO_HERO_BOTTOM]), "masks/hero.png")
    print("Inicio's masks written to", MEDIA)


def build_discovery():
    # Ver ficha, the carousel's button, a page button (mockup 13) with the info icon
    for focused in (True, False):
        save(page_button(OSD_ICONS["info"], focused), "buttons/info-{}.png".format(PAGE_BUTTON_STATES[focused]))
    save(gradient_strip(CAROUSEL_LEFT, 1920, vertical=False, color=FADE), "scrims/carousel-left.png")
    save(gradient_strip(CAROUSEL_TOP, 200, vertical=True, color=FADE), "scrims/carousel-top.png")
    save(gradient_strip(CAROUSEL_BOTTOM, 600, vertical=True, color=FADE), "scrims/carousel-bottom.png")
    save(icon(24, CALENDAR, width=1.8), "icons/calendar.png")
    print("discovery icons written to", MEDIA)


# ----- the weather beside the clock (boards L35 to L37) ------------------------------------------

# Board L37's eleven icons (kodyfin-launcher-design's source/iconos-tiempo.js), Lucide's weather set
# (ISC licence: media/weather/LICENSE-Lucide.txt) in the top bar's line: 24 units, round caps and
# joins, no fill. White on clear, so the skin tints them (the page's body colour at rest, ink on the
# focused pill), drawn at each size they show at 1080p (kodyfin.weather.ICON_SIZES): 26 px beside the
# clock (L35) and 28 in the control centre's hours with a 1.9 line, 56 for its now with a 1.6 line (L36)
WEATHER_CLOUD = "M4 14.899A7 7 0 1 1 15.71 8h1.79a4.5 4.5 0 0 1 2.5 8.242"
WEATHER_ICONS = {  # kodyfin.weather.ICONS: the board's file names in English
    "clear-day": ["M8 12a4 4 0 1 0 8 0 4 4 0 1 0-8 0", "M12 2v2", "M12 20v2", "M4.93 4.93l1.41 1.41",
                  "M17.66 17.66l1.41 1.41", "M2 12h2", "M20 12h2", "M6.34 17.66l-1.41 1.41", "M19.07 4.93l-1.41 1.41"],
    "clear-night": ["M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"],
    "partly-cloudy-day": ["M12 2v2", "M4.93 4.93l1.41 1.41", "M20 12h2", "M19.07 4.93l-1.41 1.41",
                          "M15.947 12.65a4 4 0 0 0-5.925-4.128", "M13 22H7a5 5 0 1 1 4.9-6H13a3 3 0 0 1 0 6Z"],
    "partly-cloudy-night": ["M13 16a3 3 0 1 1 0 6H7a5 5 0 1 1 4.9-6Z",
                            "M10.1 9A6 6 0 0 1 16 4a4.24 4.24 0 0 0 6 6 6 6 0 0 1-3 5.197"],
    "cloudy": ["M17.5 19H9a7 7 0 1 1 6.71-9h1.79a4.5 4.5 0 1 1 0 9Z"],
    "fog": [WEATHER_CLOUD, "M16 17H7", "M17 21H9"],
    "drizzle": [WEATHER_CLOUD, "M8 19v1", "M8 14v1", "M16 19v1", "M16 14v1", "M12 21v1", "M12 16v1"],
    "rain": [WEATHER_CLOUD, "M16 14v6", "M8 14v6", "M12 16v6"],
    "heavy-rain": [WEATHER_CLOUD, "M9.2 22l3-7", "M9 13l-3 7", "M17 13l-3 7"],
    "snow": [WEATHER_CLOUD, "M8 15h.01", "M8 19h.01", "M12 17h.01", "M12 21h.01", "M16 15h.01", "M16 19h.01"],
    "thunderstorm": ["M6 16.326A7 7 0 1 1 15.71 8h1.79a4.5 4.5 0 0 1 .5 8.973", "M13 12l-3 5h4l-3 5"],
}
WEATHER_LINE, WEATHER_LARGE_LINE = 1.9, 1.6


def build_weather():
    """media/weather/<bar, hour, large>/<icon>.png from board L37's paths, for kodyfin.weather."""
    sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
    from kodyfin import weather
    if sorted(WEATHER_ICONS) != sorted(weather.ICONS):
        sys.exit("weather icons: kodyfin.weather.ICONS and WEATHER_ICONS differ")
    for folder, size in weather.ICON_SIZES.items():
        line = WEATHER_LARGE_LINE if folder == weather.LARGE else WEATHER_LINE
        for name, paths in WEATHER_ICONS.items():
            strokes = [("line", points) for d in paths for points in svg_polylines(d)]
            save(icon(size, strokes, width=line), folder + name + ".png")
    print("weather icons written to", MEDIA / "weather")


# ----- Ajustes and Kodi's settings windows (mockups 50 to 55) ------------------------------

_SVG_TOKEN = re.compile(r"[MmLlHhVvCcSsQqTtAaZz]|[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?")


def _svg_arc_points(start, end, rx, ry, rotation, large, sweep, steps):
    """Points of an SVG elliptical arc from start to end (SVG 1.1, F.6.5), start excluded."""
    (x1, y1), (x2, y2) = start, end
    if rx == 0 or ry == 0 or start == end:
        return [end]
    phi = math.radians(rotation)
    cos, sin = math.cos(phi), math.sin(phi)
    dx, dy = (x1 - x2) / 2, (y1 - y2) / 2
    xp, yp = cos * dx + sin * dy, -sin * dx + cos * dy
    rx, ry = abs(rx), abs(ry)
    scale = xp * xp / (rx * rx) + yp * yp / (ry * ry)
    if scale > 1:
        rx, ry = rx * math.sqrt(scale), ry * math.sqrt(scale)
    num = rx * rx * ry * ry - rx * rx * yp * yp - ry * ry * xp * xp
    den = rx * rx * yp * yp + ry * ry * xp * xp
    coef = (-1 if large == sweep else 1) * math.sqrt(max(0.0, num / den)) if den else 0.0
    cxp, cyp = coef * rx * yp / ry, -coef * ry * xp / rx
    cx, cy = cos * cxp - sin * cyp + (x1 + x2) / 2, sin * cxp + cos * cyp + (y1 + y2) / 2

    def angle(ux, uy, vx, vy):
        return math.atan2(ux * vy - uy * vx, ux * vx + uy * vy)

    theta = angle(1, 0, (xp - cxp) / rx, (yp - cyp) / ry)
    delta = angle((xp - cxp) / rx, (yp - cyp) / ry, (-xp - cxp) / rx, (-yp - cyp) / ry)
    if not sweep and delta > 0:
        delta -= 2 * math.pi
    elif sweep and delta < 0:
        delta += 2 * math.pi
    count = max(2, int(steps * abs(delta) / (math.pi / 2)))
    points = []
    for k in range(1, count + 1):
        t = theta + delta * k / count
        points.append((cos * rx * math.cos(t) - sin * ry * math.sin(t) + cx,
                       sin * rx * math.cos(t) + cos * ry * math.sin(t) + cy))
    return points


def svg_polylines(d, steps=10):
    """The subpaths of an SVG path in its own units, as polylines: M, L, H, V, C, S, Q and A,
    absolute or relative, and Z. The mockups draw their icons with such paths."""
    tokens = _SVG_TOKEN.findall(d)
    lines, current, x, y, start = [], [], 0.0, 0.0, (0.0, 0.0)
    command, last_control, i = None, None, 0

    def number():
        nonlocal i
        value = float(tokens[i])
        i += 1
        return value

    while i < len(tokens):
        if tokens[i].isalpha():
            command = tokens[i]
            i += 1
            if command in "Zz":
                if current:
                    current.append(start)
                    lines.append(current)
                current, (x, y), last_control = [], start, None
                continue
        relative = command.islower()
        kind = command.upper()
        ox, oy = (x, y) if relative else (0.0, 0.0)
        if kind == "M":
            if len(current) > 1:
                lines.append(current)
            x, y = ox + number(), oy + number()
            current, start = [(x, y)], (x, y)
            command = "l" if relative else "L"  # pairs after a move are lines
            last_control = None
        elif kind == "L":
            x, y = ox + number(), oy + number()
            current.append((x, y))
            last_control = None
        elif kind == "H":
            x = (x if relative else 0.0) + number()
            current.append((x, y))
            last_control = None
        elif kind == "V":
            y = (y if relative else 0.0) + number()
            current.append((x, y))
            last_control = None
        elif kind in "CS":
            if kind == "C":
                c1 = (ox + number(), oy + number())
            else:  # the reflection of the last curve's second control point
                c1 = (2 * x - last_control[0], 2 * y - last_control[1]) if last_control else (x, y)
            c2 = (ox + number(), oy + number())
            end = (ox + number(), oy + number())
            current.extend(bezier((x, y), c1, c2, end, steps)[1:])
            last_control, (x, y) = c2, end
        elif kind == "Q":
            q = (ox + number(), oy + number())
            end = (ox + number(), oy + number())
            c1 = (x + 2 / 3 * (q[0] - x), y + 2 / 3 * (q[1] - y))
            c2 = (end[0] + 2 / 3 * (q[0] - end[0]), end[1] + 2 / 3 * (q[1] - end[1]))
            current.extend(bezier((x, y), c1, c2, end, steps)[1:])
            last_control, (x, y) = None, end
        elif kind == "A":
            rx, ry, rotation, large, sweep = number(), number(), number(), number(), number()
            end = (ox + number(), oy + number())
            current.extend(_svg_arc_points((x, y), end, rx, ry, rotation, bool(large), bool(sweep), steps))
            last_control, (x, y) = None, end
        else:
            raise ValueError("unsupported SVG path command " + command)
    if current:
        lines.append(current)
    return lines


def path_icon(size, d, width):
    """An icon from an SVG path of the mockups (24 units), white, round caps and joins."""
    return icon(size, [("line", points) for points in svg_polylines(d)], width=width)


def tinted(glyph, color):
    image = Image.new("RGBA", glyph.size, color + (255,))
    image.putalpha(glyph.getchannel("A"))
    return image


def outlined(w, h, r, fill, line, line_color):
    """A rounded box filled with one colour inside a 1.5 px line of another (None: no fill)."""
    base = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    if fill:
        base.paste(Image.new("RGBA", (w, h), fill), (0, 0), rounded_mask(w, h, r))
    if line:
        outer = np.asarray(rounded_mask(w, h, r), np.int16)
        inner = np.asarray(rounded_mask(w, h, r - line, inset=line), np.int16)
        ring = Image.fromarray(np.clip(outer - inner, 0, 255).astype(np.uint8), "L")
        base.alpha_composite(Image.composite(Image.new("RGBA", (w, h), line_color + (255,)),
                                             Image.new("RGBA", (w, h), (0, 0, 0, 0)), ring))
    return base


# Ajustes' sections (mockup 50, 26 px, a 1.8 line) and the external mark of Ajustes de Kodi
SECTION_ICONS = {
    "account": "M20 21a8 8 0 0 0-16 0M12 13a5 5 0 1 0 0-10 5 5 0 0 0 0 10Z",
    "play": "M6 4l14 8-14 8z",
    "home": "M3.5 10.5L12 4l8.5 6.5M5.5 9.5V20h13V9.5",
    "screen": "M3 5h18v12H3zM8 21h8M12 17v4",
    # Mis servicios: the services' titles, stacked cards with a play on the front one (Aplicaciones has
    # the four app tiles)
    "services": "M4 9h16v11H4zM6 6h12M8 3h8M10.5 12v5l4-2.5z",
    "kodi": "M4 7h9M17 7h3M4 12h3M11 12h9M4 17h11M19 17h1",
    "about": "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20ZM12 16v-5M12 8h.01",
    # Aplicaciones (board L23) and Ajustes de Android (L33)
    "apps": "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h6v6h-6z",
    "android": "M7 10a5 5 0 0 1 10 0v7H7zM9.5 6.5L8 4.5M14.5 6.5L16 4.5M10 9.5h.01M14 9.5h.01M4 11v5M20 11v5M10 17v3M14 17v3",
    # Juegos (board 145): a game pad
    "games": "M7.2 6.5h9.6a4.2 4.2 0 0 1 4.1 3.4l1.1 5.6a2.6 2.6 0 0 1-4.6 2.1l-1.6-2.1H8.2l-1.6 2.1a2.6 2.6 0 0 1"
             "-4.6-2.1l1.1-5.6a4.2 4.2 0 0 1 4.1-3.4zM7.6 9.4v3.8M5.7 11.3h3.8",
    # En directo: a broadcast's waves round its point (Lucide's radio), as on the rail
    "live": "M12 14a2 2 0 1 0 0-4 2 2 0 0 0 0 4ZM16.2 7.8a6 6 0 0 1 0 8.4M7.8 16.2a6 6 0 0 1 0-8.4"
            "M19.1 4.9a10 10 0 0 1 0 14.2M4.9 19.1a10 10 0 0 1 0-14.2",
}
# Enviar juegos' Olvidar dispositivos (board 147): a bin, 24 px with a 2 line
FORGET = "M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"
# Kodi's settings hub (mockup 52): its tiles' icons, 34 px with a 1.7 line
TILE_ICONS = {
    "player": "M6 4l14 8-14 8z",
    "media": "M3 5h18v14H3zM3 10h18M8 5v5M16 5v5",
    "interface": "M3 4h18v12H3zM8 20h8M12 16v4",
    "system": "M12 15a3 3 0 1 0 0-6 3 3 0 0 0 0 6ZM19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1"
              "a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3"
              "l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1"
              "a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9"
              "a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1"
              "a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1"
              "a1.7 1.7 0 0 0-1.5 1Z",
    "services": "M5 12a7 7 0 0 1 14 0M8.5 12a3.5 3.5 0 0 1 7 0M12 12v8",
    "addons": "M4 4h7v7H4zM13 4h7v7h-7zM4 13h7v7H4zM16.5 13v7M13 16.5h7",
    "profiles": "M16 19a4 4 0 0 0-8 0M12 12a3 3 0 1 0 0-6 3 3 0 0 0 0 6ZM20 19a3 3 0 0 0-3-3M17 10a2.5 2.5 0 1 0 0-5",
    "files": "M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z",
    "info": "M12 22a10 10 0 1 0 0-20 10 10 0 0 0 0 20ZM12 16v-5M12 8h.01",
    "log": "M8 6h12M8 12h12M8 18h12M4 6h.01M4 12h.01M4 18h.01",
}
# Kodi's own items that name one of its default icons (DefaultAddonsRepo.png...), which we do not
# ship: the add-on browser's first page. The rows draw these instead (KodiItemIcon), as the tiles.
KODI_ICONS = {
    "updated": "M20 12a8 8 0 0 0-14.3-4.9L4 9M4 4v5h5M4 12a8 8 0 0 0 14.3 4.9L20 15M20 20v-5h-5",
    "repo": "M4 8v12h16V8M3 4h18v4H3zM10 12h4",
    "zip": "M14 3H6v18h12V7zM14 3v4h4M10 7h2M10 10h2M10 13h2M10 16h2",
    "search": "M11 18a7 7 0 1 0 0-14 7 7 0 0 0 0 14ZM20 20l-4-4",
}
CHEVRON = "M9 6l6 6-6 6"
CHEVRON_LEFT = "M15 6l-6 6 6 6"
EXTERNAL = "M7 17L17 7M9 7h8v8"
LEVEL = "M4 18h4M4 12h10M4 6h16"
CHECK = "M5 12.5l4.5 4.5L19 7.5"
# A setting's row (mockups 51 and 53): 64 tall, radius 14, the ground's white at 4 % at rest and
# white with focus. A row that opens a list carries the chevron inside its right border, 20 px
# with its tip 10 px from the edge, so Kodi's value (label2), which ends 32 px in (the rows'
# textoffsetx), keeps 17 px clear of it.
# A row's plate keeps ROW_MARGIN px of nothing at its sides: Kodi sets a settings row as wide as its
# grouplist, which cuts what it holds at its edges, and on a scaled screen (the PC's window) the cut
# lands on a fractional pixel and took the curve's last column. Its chevron sits inside the curve,
# its glyph some 18 px from the plate's edge, the value (label2, at the button's text offset, 44)
# 20 px before it.
ROW_W, ROW_H, ROW_MARGIN = 128, 64, 2
ROW_BORDER = "18,16,34,16"
ROW_REST, ROW_FOCUS = (0xF4, 0xF5, 0xF7, 10), (0xF4, 0xF5, 0xF7, 255)
# Switch (mockup 51): 56x32, a 24 px knob 4 px in. Kodi puts a radiobutton's image 8 px from the
# right edge, so the image carries 16 px of nothing on its right and the switch ends 24 px in.
SWITCH_W, SWITCH_H, SWITCH_PAD = 56, 32, 16
# The settings screens' glow: radial-gradient(circle at 10% 0%, rgba(110,128,170,.14), transparent 40%)
SETTINGS_GLOW = {"centre": (0.10 * 1920, 0.0), "share": 0.40, "color": (110, 128, 170), "alpha": 0.14}


def switch(on, focused):
    """A switch's image. On: a white track with the knob cut out, tinted with the accent by the
    skin, so the row shows through the knob (dark at rest, white on the focused row). Off: the
    mockup's colours, baked."""
    w, h = SWITCH_W + SWITCH_PAD, SWITCH_H
    image = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    track = rounded_mask(SWITCH_W, SWITCH_H, SWITCH_H / 2)
    knob_x = 28 if on else 4
    knob = Image.new("L", (SWITCH_W * SS, SWITCH_H * SS), 0)
    ImageDraw.Draw(knob).ellipse([knob_x * SS, 4 * SS, (knob_x + 24) * SS - 1, 28 * SS - 1], fill=255)
    knob = downsample(knob, (SWITCH_W, SWITCH_H))
    if on:
        alpha = np.clip(np.asarray(track, np.int16) - np.asarray(knob, np.int16), 0, 255).astype(np.uint8)
        part = Image.new("RGBA", (SWITCH_W, SWITCH_H), (255, 255, 255, 0))
        part.putalpha(Image.fromarray(alpha, "L"))
        image.paste(part, (0, 0))
        return image
    track_color = (10, 11, 14, 46) if focused else (0xF4, 0xF5, 0xF7, 46)
    knob_color = (0xF4, 0xF5, 0xF7, 255) if focused else (10, 11, 14, 255)
    layer = Image.new("RGBA", (SWITCH_W, SWITCH_H), (0, 0, 0, 0))
    layer.paste(Image.new("RGBA", (SWITCH_W, SWITCH_H), track_color), (0, 0), track)
    layer.alpha_composite(Image.composite(Image.new("RGBA", (SWITCH_W, SWITCH_H), knob_color),
                                          Image.new("RGBA", (SWITCH_W, SWITCH_H), (0, 0, 0, 0)), knob))
    image.paste(layer, (0, 0))
    return image


def row_plate(w, h, r, rgba, margin=ROW_MARGIN, line=None):
    """A rounded plate (or its line, line px wide) with margin px of nothing at its sides, its colour
    whole where its corners fade out, so no darker rim shows on a light page."""
    mask = Image.new("L", (w, h), 0)
    inner_w = w - 2 * margin
    if line:
        outer = np.asarray(rounded_mask(inner_w, h, r), np.int16)
        inner = np.asarray(rounded_mask(inner_w, h, r - line, inset=line), np.int16)
        mask.paste(Image.fromarray(np.clip(outer - inner, 0, 255).astype(np.uint8), "L"), (margin, 0))
    else:
        mask.paste(rounded_mask(inner_w, h, r), (margin, 0))
    plate = Image.new("RGBA", (w, h), tuple(rgba[:3]) + (0,))
    alpha = np.asarray(mask, np.float32) * rgba[3] / 255
    plate.putalpha(Image.fromarray(alpha.round().astype(np.uint8), "L"))
    return plate


def settings_row(focused, rest=None, focus=None, ink=None, body=None):
    """A row that opens something: its plate and the chevron in its right border (ROW_BORDER).
    The colours are the dark modes' unless given (Claro's, build_light)."""
    plate = row_plate(ROW_W, ROW_H, 14, (focus or ROW_FOCUS) if focused else (rest or ROW_REST))
    glyph = tinted(path_icon(20, CHEVRON, 2.2), (ink or INK) if focused else (body or BODY_INK))
    plate.alpha_composite(glyph, (ROW_W - ROW_MARGIN - 30, (ROW_H - 20) // 2))
    return plate


def level_button(focused):
    """Kodi's Nivel button (mockup 53): an outline at rest, white with focus, the level icon at 22
    inside the left border (border 60,16,16,16), so Kodi's label starts after it."""
    w, h = 112, 64
    if focused:
        image = outlined(w, h, 14, ROW_FOCUS, None, None)
    else:
        image = outlined(w, h, 14, None, 1.5, (0x2E, 0x32, 0x3B))
    image.alpha_composite(tinted(path_icon(22, LEVEL, 1.8), INK if focused else BODY_INK), (22, 21))
    return image


def build_settings():
    """Ajustes (mockups 50 and 51) and Kodi's settings windows in our look (52 to 55): the icons
    of the sections and of the hub's tiles, the rows, switches, slider, spin arrows and Nivel
    button of Kodi's settings, the context menu's panel and the screens' glow (media/settings)."""
    for name, d in SECTION_ICONS.items():
        save(path_icon(26, d, 1.8), "settings/section-{}.png".format(name))
    for name, d in TILE_ICONS.items():
        save(path_icon(34, d, 1.7), "settings/tile-{}.png".format(name))
    for name, d in KODI_ICONS.items():
        save(path_icon(34, d, 1.7), "settings/kodi-{}.png".format(name))
    save(path_icon(28, TILE_ICONS["files"], 1.8), "settings/folder.png")
    save(path_icon(24, FORGET, 2), "settings/forget.png")
    save(path_icon(20, EXTERNAL, 2), "settings/external.png")
    save(path_icon(20, CHEVRON, 2.2), "settings/chevron.png")
    save(path_icon(24, CHEVRON_LEFT, 2.2), "settings/spin-left.png")
    save(path_icon(24, CHEVRON, 2.2), "settings/spin-right.png")
    save(path_icon(24, CHECK, 2.4), "settings/check.png")
    for focused in (False, True):
        suffix = "-focus" if focused else ""
        save(settings_row(focused), "settings/row-more{}.png".format(suffix))
        save(level_button(focused), "settings/level{}.png".format(suffix))
    # Every other row's plate and a dialog button's line, with the same room at their sides (9-slice,
    # border 20,16,20,16), white for the skin to tint; and the hairline between groups of settings,
    # inset 24 px and with 12 px of air above and below it (border 24,12,24,12)
    save(white(row_plate(48, 40, 14, (255, 255, 255, 255)).getchannel("A")), "settings/row.png")
    save(white(row_plate(48, 40, 14, (255, 255, 255, 255), line=1.5).getchannel("A")), "settings/row-outline.png")
    # The same for rows of radius 12 (the panels' rows; border 18,14,18,14)
    save(white(row_plate(44, 36, 12, (255, 255, 255, 255)).getchannel("A")), "settings/row12.png")
    hairline = Image.new("L", (56, 25), 0)
    hairline.paste(255, (24, 12, 32, 13))
    save(white(hairline), "settings/separator.png")
    # A colour setting's swatch (colorbutton 15): 32 px, radius 8, 24 px of nothing on its right,
    # as Kodi puts it at the row's right edge
    swatch = Image.new("L", (56, 32), 0)
    swatch.paste(rounded_mask(32, 32, 8), (0, 0))
    save(white(swatch), "settings/swatch.png")
    # Ajustes' Color de acento (mockup 130): the focus ring round a 60 px swatch, 4 px out from it,
    # 4 px wide, so the row shows between them
    outer = np.asarray(rounded_mask(76, 76, 38), np.int16)
    inner = np.asarray(rounded_mask(76, 76, 34, inset=4), np.int16)
    save(white(Image.fromarray(np.clip(outer - inner, 0, 255).astype(np.uint8), "L")), "settings/swatch-ring.png")
    save(switch(True, False), "settings/switch-on.png")
    save(switch(False, False), "settings/switch-off.png")
    save(switch(False, True), "settings/switch-off-focus.png")
    # Slider (mockup 53): a 6 px track inside a strip as tall as the 20 px nib, as Kodi scales the
    # nib by the bar's height; the skin colours both
    bar = Image.new("L", (64, 20), 0)
    bar.paste(rounded_mask(64, 6, 3), (0, 7))
    save(white(bar), "settings/slider-bar.png")
    save(white(rounded_mask(20, 20, 10)), "settings/slider-nib.png")
    # The context menu's panel (Kodi resizes it to its buttons): fill and line baked, as one image
    save(outlined(96, 96, 20, (0x12, 0x14, 0x19, 255), 1.5, (0x23, 0x26, 0x2D)), "settings/dialog.png")
    # Kodi's screen calibration (SettingsScreenCalibration.xml): the corners to move (128 px, a 4 px
    # bracket and its arrow), the circle that shows the pixel ratio, the subtitles' line (40 px
    # of nothing above and below it, as Kodi expects) and the reset mark
    big = 128 * SS
    corner = Image.new("L", (big, big), 0)
    draw = ImageDraw.Draw(corner)
    line = 4 * SS
    draw.rectangle([0, 0, 72 * SS, line], fill=255)
    draw.rectangle([0, 0, line, 72 * SS], fill=255)
    draw.line([(18 * SS, 18 * SS), (64 * SS, 64 * SS)], fill=255, width=3 * SS)
    draw.line([(18 * SS, 18 * SS), (40 * SS, 18 * SS)], fill=255, width=3 * SS)
    draw.line([(18 * SS, 18 * SS), (18 * SS, 40 * SS)], fill=255, width=3 * SS)
    corner = downsample(corner, (128, 128))
    save(white(corner), "settings/calibrate-topleft.png")
    save(white(corner.transpose(Image.ROTATE_180)), "settings/calibrate-bottomright.png")
    ring = Image.new("L", (500 * 2, 500 * 2), 0)
    ImageDraw.Draw(ring).ellipse([4, 4, 996, 996], outline=255, width=8)
    save(white(ring.resize((500, 500), Image.LANCZOS)), "settings/calibrate-ratio.png")
    bar = Image.new("L", (380, 90), 0)
    bar.paste(rounded_mask(380, 10, 5), (0, 40))
    save(white(bar), "settings/calibrate-subtitles.png")
    strokes, width, fills = ACTION_ICONS["restart"]
    save(icon(100, strokes, width=width, fills=fills), "settings/calibrate-reset.png")
    # The glow at a quarter of the screen's size, stretched by Kodi, as Mi lista's
    w, h, scale = 480, 270, 4
    ys, xs = np.mgrid[0:h, 0:w].astype(np.float64)
    xs, ys = (xs + 0.5) * scale, (ys + 0.5) * scale
    cx, cy = SETTINGS_GLOW["centre"]
    reach = SETTINGS_GLOW["share"] * max(np.hypot(x - cx, y - cy) for x in (0, 1920) for y in (0, 1080))
    alpha = np.clip(1 - np.hypot(xs - cx, ys - cy) / reach, 0, 1) * SETTINGS_GLOW["alpha"]
    rgba = np.zeros((h, w, 4), np.uint8)
    rgba[..., :3] = SETTINGS_GLOW["color"]
    rgba[..., 3] = (alpha * 255).round().astype(np.uint8)
    save(Image.fromarray(rgba, "RGBA"), "backgrounds/settings.png")
    print("settings textures written to", MEDIA / "settings")


# ----- the skips and the next episode (mockups 60 to 64) ---------------------------------------------

UNDO_ICON = ([("line", [(9, 14), (4, 9), (9, 4)]), ("line", [(4, 9), (14.5, 9)]), svg_arc(14.5, 9, 14.5, 20, 5.5),
              ("line", [(14.5, 20), (11, 20)])], 2.2, [])
DONE_ICON = ([("line", [(5, 12.5), (9.5, 17), (19, 7.5)])], 2.2, [])
CARD_PLAY_ICON = ([], 2, [[(7, 4.5), (7, 19.5), (19, 12)]])
SKIP_TEXT = (0xF4, 0xF5, 0xF7)
SKIP_INK = (0x0A, 0x0B, 0x0E)
SKIP_BODY = (0xC9, 0xCC, 0xD3)
SKIP_LINE = (0x2E, 0x32, 0x3B)


def pill_layer(size, box, radius, colour, alpha=255, outline=0.0):
    """A pill, or its outline `outline` px wide, at box (x, y, w, h) in an image of `size`."""
    w, h = size
    x, y, bw, bh = box
    mask = Image.new("L", (w * SS, h * SS), 0)
    draw = ImageDraw.Draw(mask)
    draw.rounded_rectangle([x * SS, y * SS, (x + bw) * SS - 1, (y + bh) * SS - 1], radius=radius * SS, fill=255)
    if outline:
        inset = outline * SS
        draw.rounded_rectangle([x * SS + inset, y * SS + inset, (x + bw) * SS - 1 - inset, (y + bh) * SS - 1 - inset],
                               radius=radius * SS - inset, fill=0)
    mask = downsample(mask, size).point(lambda a: int(a * alpha / 255))
    layer = Image.new("RGBA", size, colour + (0,))
    layer.putalpha(mask)
    return layer


def tinted_icon(spec, size, colour):
    strokes, width, fills = spec
    glyph = icon(size, strokes, width=width, fills=fills)
    tinted = Image.new("RGBA", glyph.size, colour + (255,))
    tinted.putalpha(glyph.getchannel("A"))
    return tinted


def ringed(size, ring_box, ring_radius, pill_box, pill_radius):
    """A white pill in a 4 px ring of white at 25 %, the pill covering the ring's inside instead of
    adding to it."""
    image = pill_layer(size, ring_box, ring_radius, SKIP_TEXT, 64)
    pill = pill_layer(size, pill_box, pill_radius, SKIP_TEXT)
    image.paste(pill, (0, 0), pill.getchannel("A"))
    return image


def build_skips():
    """Saltar intro and its undo (mockups 60 and 62) and the next-episode card (mockups 63 and 64), in
    media/osd. Buttons Kodi sizes to their label are 9-slice: the left border holds the round end
    and the icon, and the label's first spaces leave the icon's room. A focused button keeps a 4 px
    ring round it, so both states are one size."""
    # Saltar intro: 72 tall, radius 36, the icon at 28 px 26 in; in focus white in its ring, at rest
    # the ground at 55 % with a 1.5 px edge of white at 55 %. border="72,0,40,0"
    size = (120, 80)
    for state in ("focus", "nofocus"):
        if state == "focus":
            image, colour = ringed(size, (0, 0, 120, 80), 40, (4, 4, 112, 72), 36), SKIP_INK
        else:
            image = pill_layer(size, (4, 4, 112, 72), 36, SKIP_INK, 140)
            image.alpha_composite(pill_layer(size, (4, 4, 112, 72), 36, SKIP_TEXT, 140, outline=1.5))
            colour = SKIP_TEXT
        image.alpha_composite(tinted_icon(OSD_ICONS["skip"], 28, colour), (30, 26))
        save(image, "osd/skip72-{}.png".format(state))

    # Ver la intro: 64 tall, radius 32, the undo arrow at 24 px 22 in, in focus. border="62,0,36,0"
    image = ringed((106, 72), (0, 0, 106, 72), 36, (4, 4, 98, 64), 32)
    image.alpha_composite(tinted_icon(UNDO_ICON, 24, SKIP_INK), (26, 24))
    save(image, "osd/undo-focus.png")
    # Intro saltada's check, 26 px
    save(tinted_icon(DONE_ICON, 26, SKIP_TEXT), "osd/icons/done.png")

    # The card's buttons: 56 tall pills, white in focus, outlined in the line colour at rest; Ver
    # ahora with its play icon at 22 px, 20 in (border="54,0,28,0"), the other plain (border 28)
    for state in ("focus", "nofocus"):
        if state == "focus":
            play = pill_layer((90, 56), (0, 0, 90, 56), 28, SKIP_TEXT)
            plain = pill_layer((64, 56), (0, 0, 64, 56), 28, SKIP_TEXT)
        else:
            play = pill_layer((90, 56), (0, 0, 90, 56), 28, SKIP_LINE, outline=1.5)
            plain = pill_layer((64, 56), (0, 0, 64, 56), 28, SKIP_LINE, outline=1.5)
        play.alpha_composite(tinted_icon(CARD_PLAY_ICON, 22, SKIP_INK if state == "focus" else SKIP_BODY), (20, 17))
        save(play, "osd/card-play-{}.png".format(state))
        save(plain, "osd/card-button-{}.png".format(state))

    # The card's picture: 288x162, radius 12
    save(white(rounded_mask(288, 162, 12)), "masks/still.png")
    # The countdown's line: rows 202 to 206 of the card's inside (1.5 px in from its 20 px corners,
    # where CSS clips it), so its ends follow the corners. The steps take its left end (border 24),
    # the last one both ends.
    inside = Image.new("L", (800 * SS, 208 * SS), 0)
    ImageDraw.Draw(inside).rounded_rectangle([int(1.5 * SS), int(1.5 * SS), int(798.5 * SS) - 1, int(206.5 * SS) - 1],
                                             radius=int(18.5 * SS), fill=255)
    strip = downsample(inside, (800, 208)).crop((0, 202, 800, 206))
    solid = Image.new("L", (8, 4), 255)
    one = Image.new("L", (32, 4), 0)
    one.paste(strip.crop((0, 0, 24, 4)), (0, 0))
    one.paste(solid, (24, 0))
    save(white(one), "osd/countdown-left.png")
    both = Image.new("L", (56, 4), 0)
    both.paste(strip.crop((0, 0, 24, 4)), (0, 0))
    both.paste(solid, (24, 0))
    both.paste(strip.crop((776, 0, 800, 4)), (32, 0))
    save(white(both), "osd/countdown-full.png")
    print("skip and next-episode textures written to", MEDIA / "osd")


# ----- the setup wizard (mockups 88 to 92) -----------------------------------------------------

# Its buttons' icons (24 px, a 2 line) and the welcome's "ten a mano" (26 px, 1.8), from the boards
SETUP_BUTTON_ICONS = {
    "play": "M7 5v14l11-7z",
    "keyboard": "M3 6h18v12H3zM7 10h.01M11 10h.01M15 10h.01M7 14h10",
    "next": "M5 12h14M13 6l6 6-6 6",
    "edit": "M4 7h16M4 12h10M4 17h7",
    "home": "M3.5 10.5L12 4l8.5 6.5M5.5 9.5V20h13V9.5",
    "retry": "M4 4v6h6M5.5 15a7 7 0 1 0 1.6-7.4L4 10",
    "phone": "M8 2.5h8a1.5 1.5 0 0 1 1.5 1.5v16a1.5 1.5 0 0 1-1.5 1.5H8A1.5 1.5 0 0 1 6.5 20V4A1.5 1.5 0 0 1 8 2.5zM11 18h2",
    "user": "M20 21a8 8 0 0 0-16 0M12 13a5 5 0 1 0 0-10 5 5 0 0 0 0 10Z",
}
SETUP_NEED_ICONS = {
    "phone": SETUP_BUTTON_ICONS["phone"],
    "key": "M7.5 16.5a4 4 0 1 1 3.6-5.7L20.5 10.8v3.4h-2.4v2.2h-2.6v-2.2h-4.4a4 4 0 0 1-3.6 2.3zM7.2 12.5v.01",
    "user": SETUP_BUTTON_ICONS["user"],
}


def setup_icon():
    """script.kodyfin.setup's icon: the skin's K, its dot a check in the accent."""
    from PIL import ImageFont
    size = 256
    image = Image.new("RGB", (size, size), (0x0A, 0x0B, 0x0E))
    draw = ImageDraw.Draw(image)
    font = ImageFont.truetype(str(FONTS / "Archivo-ExpandedExtraBold.ttf"), 150)
    box = draw.textbbox((0, 0), "K", font=font)
    x = (size - (box[2] - box[0])) / 2 - box[0] - 22
    y = (size - (box[3] - box[1])) / 2 - box[1]
    draw.text((x, y), "K", font=font, fill=(0xF4, 0xF5, 0xF7))
    disc = Image.new("L", (64 * SS, 64 * SS), 0)
    ImageDraw.Draw(disc).ellipse([0, 0, 64 * SS - 1, 64 * SS - 1], fill=255)
    image.paste((0x5E, 0xE6, 0xB8), (170, 150), downsample(disc, (64, 64)))
    check = icon(40, [("line", [(5, 12.5), (9.5, 17), (19, 7.5)])], width=3.2)
    image.paste((0x0A, 0x0B, 0x0E), (182, 162), check.getchannel("A"))
    path = REPO / "addons" / "script.kodyfin.setup" / "resources" / "icon.png"
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path, optimize=True)


def build_setup():
    """The wizard's steps: a 32 px disc (done in the accent, the one on show in white) and ring (to
    do, skipped) with an 18 px check, the checklist's 28 px ones with a 16 px check, the buttons'
    and the welcome's icons (media/setup), and the add-on's icon."""
    for size, name in ((32, "step"), (28, "row")):
        big = size * SS
        disc = Image.new("L", (big, big), 0)
        ImageDraw.Draw(disc).ellipse([0, 0, big - 1, big - 1], fill=255)
        save(white(downsample(disc, (size, size))), "setup/{}-dot.png".format(name))
        ring = Image.new("L", (big, big), 0)
        ImageDraw.Draw(ring).ellipse([SS, SS, big - 1 - SS, big - 1 - SS], outline=255, width=2 * SS)
        save(white(downsample(ring, (size, size))), "setup/{}-ring.png".format(name))
    save(icon(18, [("line", [(5, 12.5), (9.5, 17), (19, 7.5)])], width=3), "setup/step-check.png")
    save(icon(16, [("line", [(5, 12.5), (9.5, 17), (19, 7.5)])], width=3), "setup/row-check.png")
    for name, d in SETUP_BUTTON_ICONS.items():
        save(path_icon(24, d, 2), "setup/button-{}.png".format(name))
    for name, d in SETUP_NEED_ICONS.items():
        save(path_icon(26, d, 1.8), "setup/need-{}.png".format(name))
    # The QR code's white card (radius 20; the wizard's PNG goes inside it)
    save(white(rounded_mask(64, 64, 20)), "setup/card.png")
    setup_icon()
    print("setup textures written to", MEDIA / "setup")
# ----- the rating (mockups 38, 39 and 75 to 77) ------------------------------------------------------

# Lucide's thumbs, as the boards draw them (FinTitulo.dc.html), in 24 units: the hand and the cuff's
# line. Me encanta is two thumbs in a 28 by 26 box ("0 -1 28 26"): one at (-1, -2), the other at (5, 2)
# in front of it.
THUMB_UP = ("M15 5.88 14 10h5.83a2 2 0 0 1 1.92 2.56l-2.33 8A2 2 0 0 1 17.5 22H4a2 2 0 0 1-2-2v-8a2 2 0 0 1 "
            "2-2h2.76a2 2 0 0 0 1.79-1.11L12 2a3.13 3.13 0 0 1 3 3.88Z")
THUMB_UP_CUFF = "M7 10v12"
THUMB_DOWN = ("M9 18.12 10 14H4.17a2 2 0 0 1-1.92-2.56l2.33-8A2 2 0 0 1 6.5 2H20a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-2.76"
              "a2 2 0 0 0-1.79 1.11L12 22a3.13 3.13 0 0 1-3-3.88Z")
THUMB_DOWN_CUFF = "M17 14V2"
RATINGS = ("down", "up", "love")
RATE_LINE = 1.8  # the thumbs' stroke, in their units (Me encanta's 1.7)
LOVE_GAP = 1.4  # units cleared round the front thumb of Me encanta when filled, so the two read apart


def _thumb_masks(kind, scale, offset, width):
    """(fill, outline, cuff) masks of one thumb at `scale` px a unit, moved by `offset` units, on a
    canvas the caller sizes through the draw functions it returns."""
    hand, cuff = (THUMB_DOWN, THUMB_DOWN_CUFF) if kind == "down" else (THUMB_UP, THUMB_UP_CUFF)
    ox, oy = offset

    def points(d):
        return [[((x + ox) * scale, (y + oy) * scale) for x, y in line] for line in svg_polylines(d)]
    return points(hand), points(cuff), width * scale


def rating_glyph(kind, filled, width_px):
    """A rating's icon as an L mask `width_px` wide: an empty or filled thumb down or up, or the two
    thumbs of Me encanta. Filled, the cuff's line is cut out of the hand, and the front thumb of Me
    encanta keeps a gap round it."""
    love = kind == "love"
    units_w, units_h = (28.0, 26.0) if love else (24.0, 24.0)
    scale = width_px * SS / units_w
    size = (int(round(units_w * scale)), int(round(units_h * scale)))
    shift = (0.0, 1.0) if love else (0.0, 0.0)  # the 28x26 box starts at y -1
    line = 1.7 if love else RATE_LINE

    def draw_mask(polylines, stroke, fill=False):
        mask = Image.new("L", size, 0)
        draw = ImageDraw.Draw(mask)
        for points in polylines:
            if fill and len(points) > 2:
                draw.polygon(points, fill=255)
            if stroke:
                draw.line(points, fill=255, width=max(1, round(stroke)), joint="curve")
                for x, y in (points[0], points[-1]):
                    draw.ellipse([x - stroke / 2, y - stroke / 2, x + stroke / 2, y + stroke / 2], fill=255)
        return np.asarray(mask, np.int16)

    def thumb(thumb_kind, offset):
        hand, cuff, stroke = _thumb_masks(thumb_kind, scale, (offset[0] + shift[0], offset[1] + shift[1]), line)
        return hand, cuff, stroke

    if not love:
        hand, cuff, stroke = thumb(kind, (0, 0))
        if filled:
            mask = np.maximum(draw_mask(hand, stroke, fill=True), 0) - draw_mask(cuff, stroke * 1.1)
        else:
            mask = np.maximum(draw_mask(hand, stroke), draw_mask(cuff, stroke))
    else:
        back_hand, back_cuff, stroke = thumb("up", (-1, -2))
        front_hand, front_cuff, _ = thumb("up", (5, 2))
        front_area = draw_mask(front_hand, stroke, fill=True)
        if filled:
            back = draw_mask(back_hand, stroke, fill=True) - draw_mask(back_cuff, stroke * 1.1)
            back = back - draw_mask(front_hand, stroke + 2 * LOVE_GAP * scale, fill=True)
            front = front_area - draw_mask(front_cuff, stroke * 1.1)
            mask = np.maximum(back, front)
        else:
            back = np.maximum(draw_mask(back_hand, stroke), draw_mask(back_cuff, stroke)) - front_area
            mask = np.maximum(back, np.maximum(draw_mask(front_hand, stroke), draw_mask(front_cuff, stroke)))
    mask = Image.fromarray(np.clip(mask, 0, 255).astype(np.uint8), "L")
    return downsample(mask, (int(round(size[0] / SS)), int(round(size[1] / SS))))


def _place_glyph(base, glyph, colour, centre):
    tinted = Image.new("RGBA", glyph.size, colour + (255,))
    tinted.putalpha(glyph)
    base.alpha_composite(tinted, (int(round(centre[0] - glyph.size[0] / 2)), int(round(centre[1] - glyph.size[1] / 2))))


def rate_circle(size, kind, focused, filled, picked, icon_width, rest_fill=None):
    """A round rating button `size` px across: focused, white with a dark icon; at rest an outline
    round the icon in the body colour. filled: the icon filled, and white at rest (a rating given);
    picked: at rest the outline white too (the rating given among the three). rest_fill: the inside
    at rest (the page's ground at 40 %), else clear."""
    image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    disc = rounded_mask(size, size, size / 2)
    if focused:
        image.paste(Image.new("RGBA", (size, size), TEXT_INK + (255,)), (0, 0), disc)
    else:
        if rest_fill:
            image.paste(Image.new("RGBA", (size, size), rest_fill), (0, 0), disc)
        inner = rounded_mask(size, size, size / 2 - 1.5, inset=1.5)
        ring = Image.fromarray(np.clip(np.asarray(disc, np.int16) - np.asarray(inner, np.int16), 0, 255)
                               .astype(np.uint8), "L")
        line = (TEXT_INK if picked else SKIP_LINE) + (255,)
        image.alpha_composite(Image.composite(Image.new("RGBA", (size, size), line),
                                              Image.new("RGBA", (size, size), (0, 0, 0, 0)), ring))
    colour = INK if focused else TEXT_INK if filled else BODY_INK
    _place_glyph(image, rating_glyph(kind, filled, icon_width), colour, (size / 2, size / 2))
    return image


def rate_page_button(kind, focused, filled):
    """Valorar's page button (94x64, border 60,16,26,16, as page_button): its icon at 22,20, an
    empty thumb up before a rating, the rating's own icon filled and white after one."""
    w, h = 94, 64
    base = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    body = Image.new("RGBA", (w, h), TEXT_INK + (255,) if focused else (10, 11, 14, 102))
    base.paste(body, (0, 0), rounded_mask(w, h, 14))
    if not focused:
        outer = np.asarray(rounded_mask(w, h, 14), np.int16)
        inner = np.asarray(rounded_mask(w, h, 12.5, inset=1.5), np.int16)
        ring = Image.fromarray(np.clip(outer - inner, 0, 255).astype(np.uint8), "L")
        base.alpha_composite(Image.composite(Image.new("RGBA", (w, h), SKIP_LINE + (255,)),
                                             Image.new("RGBA", (w, h), (0, 0, 0, 0)), ring))
    colour = INK if focused else TEXT_INK if filled else BODY_INK
    _place_glyph(base, rating_glyph(kind, filled, 24), colour, (22 + 12, 20 + 12))
    return base


def build_rating():
    """The rating's buttons: Valorar on the item pages (mockup 75: its page button and its round one,
    empty or with the rating given), the three it opens (round, 64 px: empty, or the rating given
    picked out), and the end panel's three (mockups 38, 39 and 77: 80 px over the video, the icon 34
    px, Me encanta's 40), and the end panel's scrim."""
    veil = (10, 11, 14, 102)  # a page button's inside at rest: the ground at 40 %
    for focused in (True, False):
        state = PAGE_BUTTON_STATES[focused]
        save(rate_page_button("up", focused, False), "buttons/rate-{}.png".format(state))
        save(rate_circle(ROUND_BUTTON, "up", focused, False, False, ROUND_ICON, veil),
             "buttons/round-rate-{}.png".format(state))
        for kind in RATINGS:
            round_icon = 30 if kind == "love" else ROUND_ICON
            # Valorar with the rating given: the row's line, the rating's icon filled
            save(rate_page_button(kind, focused, True), "buttons/rate{}-{}.png".format(kind, state))
            save(rate_circle(ROUND_BUTTON, kind, focused, True, False, round_icon, veil),
                 "buttons/round-rate{}-{}.png".format(kind, state))
            for picked in (False, True):
                suffix = "picked" if picked else ""
                # The three Valorar opens: empty, or the rating given, filled in a white line
                save(rate_circle(ROUND_BUTTON, kind, focused, picked, picked, round_icon, veil),
                     "buttons/round-{}{}-{}.png".format(kind, suffix, state))
                # The end panel's, over the video: clear inside
                save(rate_circle(80, kind, focused, picked, picked, 40 if kind == "love" else 34),
                     "osd/rate-{}{}-{}.png".format(kind, suffix, state))
    # The end panel's scrim (mockup 38): clear to the ground at 90 % over 150 px, whole by 210, then
    # the ground (white.png) below it
    save(gradient_strip([(0, 0), (150 / 210.0, 0.9), (1, 1.0)], 210, vertical=True), "scrims/end.png")
    print("rating textures written to", MEDIA)


# ----- Claro's look of the textures with their colours baked in -------------------------------

# A texture of two or three colours (a page button's fill, line and icon) cannot follow the mode
# with one tint, so Claro has its own copy in media/light/, which the skin picks as a window loads
# (the Look* includes in Includes.xml). Each is recoloured from the dark one, pixel by pixel: a
# pixel is a page colour or a blend of two of them (an icon's edge over its fill), and keeps its
# place along that pair as Claro's two colours. A settings row at rest changes its role (a white
# plate on the light page, as Ajustes' rows), so it is drawn again instead.
LIGHT_TEXTURES = ("buttons/*.png", "grid/*-on*.png", "grid/*-off*.png", "grid/clear-quiet*.png",
                  "pills/*.png", "settings/switch-off*.png", "settings/level*.png", "settings/dialog.png")
LIGHT_PAIRS = ("text", "ink", "body", "meta", "quiet", "line", "dialog", "dialogline", "inksub")


def recolour(image, pairs):
    """image with each pixel moved from the dark colours to Claro's along pairs [(dark rgb, light rgb)]."""
    rgba = np.asarray(image.convert("RGBA"), np.float64).copy()
    rgb = rgba[..., :3].reshape(-1, 3)
    dark = np.array([p[0] for p in pairs], np.float64)
    light = np.array([p[1] for p in pairs], np.float64)
    best = np.full(len(rgb), np.inf)
    out = rgb.copy()
    n = len(pairs)
    for i in range(n):
        for j in range(i, n):
            a, b = dark[i], dark[j]
            d = b - a
            length = float(d @ d)
            t = np.zeros(len(rgb)) if length == 0 else np.clip((rgb - a) @ d / length, 0, 1)
            near = a + t[:, None] * d
            dist = np.linalg.norm(rgb - near, axis=1)
            better = dist < best
            best[better] = dist[better]
            out[better] = light[i] + t[better, None] * (light[j] - light[i])
    alpha = rgba[..., 3].reshape(-1)
    stray = (alpha > 48) & (best > 14)
    if stray.any():
        print("  recolour: {} pixels far from the page's colours (worst {:.0f})".format(int(stray.sum()), best[stray].max()))
    rgba[..., :3] = out.reshape(rgba.shape[:2] + (3,))
    return Image.fromarray(rgba.round().clip(0, 255).astype(np.uint8), "RGBA")


def build_light():
    """media/light/: Claro's copies of the textures whose colours are baked in (LIGHT_TEXTURES)."""
    palette = _palette()
    dark, light = palette.colours("dark"), palette.colours("light")
    rgb = lambda value: tuple(int(value[i:i + 2], 16) for i in (2, 4, 6))  # noqa: E731
    pairs = [(rgb(dark[name]), rgb(light[name])) for name in LIGHT_PAIRS]
    pairs.append((rgb(dark["accent"]), rgb(light["accent"])))  # the person page's dot: Menta's
    count = 0
    for pattern in LIGHT_TEXTURES:
        for path in sorted(MEDIA.glob(pattern)):
            relative = path.relative_to(MEDIA).as_posix()
            save(recolour(Image.open(path), pairs), "light/" + relative)
            count += 1
    # A Kodi settings row: at rest a white plate (panelrow), focused the text colour, the chevron in
    # the ink or the body colour. The plate keeps its colour whole where its corners fade out: pasted
    # over a clear black, its edge would darken into a grey rim on the light page.
    rest, focus = light["panelrow"], light["text"]
    for focused in (False, True):
        plate = settings_row(focused, rest=rgb(rest) + (int(rest[:2], 16),), focus=rgb(focus) + (255,),
                             ink=rgb(light["ink"]), body=rgb(light["body"]))
        save(plate, "light/settings/row-more{}.png".format("-focus" if focused else ""))
        count += 1
    print("Claro's textures written to", MEDIA / "light", "({} files)".format(count))


# ----- colour themes (kodyfin.palette) ------------------------------------------------------

COLORS = SKIN / "colors"
BOARD_PALETTE = REPO / "docs" / "mockups" / "source" / "TemaPaleta.js"


def _palette():
    sys.path.insert(0, str(REPO / "addons" / "script.module.kodyfin" / "lib"))
    from kodyfin import palette
    return palette


def _colour_lines(named, palette, only=None):
    lines, section = [], None
    sections = (("dark.", "Dark in every mode: the player, the screensaver and text over artwork (the page's "
                          "colours as the dark mode draws them)"),
                ("swatch.", "Ajustes' Color de acento: each accent as drawn in this mode"),
                ("look.", "Ajustes' Modo: a preview of each mode, with this theme's accent"))
    page = {entry[0] for entry in palette.PAGE}
    for name, value in named.items():
        if only is not None and name not in only:
            continue
        heading = next((text for prefix, text in sections if name.startswith(prefix)), None)
        if heading is None:
            heading = ("The page: follows the mode" if name in page else
                       "The same in every mode: the player's, the screensaver's and what lies on artwork")
        if heading != section:
            lines.append("  <!-- {} -->".format(heading))
            section = heading
        if not name.startswith(("dark.", "swatch.", "look.")):
            lines.append("  <!-- {} -->".format(palette.comment(name).replace("--", "-")))
        lines.append('  <color name="{}">{}</color>'.format(name, value))
    return lines


def build_themes():
    """colors/defaults.xml (Oscuro with Menta, Kodi's "Skin default"), a colour theme for every other
    mode and accent with what differs from it, and the boards' palette."""
    palette = _palette()
    COLORS.mkdir(parents=True, exist_ok=True)
    default = palette.colours()
    header = ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!-- Written by tools/skin_assets.py themes from "
              "kodyfin.palette: edit the table there and run it again. AARRGGBB. -->\n")
    text = header + ("<!-- Kodyfin's colours: Oscuro with Menta, Kodi's \"Skin default\". Every other mode and "
                     "accent is a colour theme in this folder (Ajustes, Pantalla: Modo and Color de acento), "
                     "which Kodi loads over these. -->\n<colors>\n")
    text += "\n".join(_colour_lines(default, palette)) + "\n</colors>\n"
    (COLORS / "defaults.xml").write_text(text, encoding="utf-8", newline="\n")
    written = {"defaults.xml"}
    for mode, accent, theme in palette.themes():
        if theme == palette.DEFAULT_THEME:
            continue
        named = palette.colours(mode, accent)
        changed = [name for name, value in named.items() if default[name] != value]
        text = header + "<!-- Colour theme {}: Ajustes' Modo {} with Color de acento {} (Pantalla); Kodi's " \
                        "lookandfeel.skincolors. Kodi takes every colour not here from defaults.xml. -->\n" \
                        "<colors>\n".format(theme, mode, accent)
        text += "\n".join(_colour_lines(named, palette, only=set(changed))) + "\n</colors>\n"
        (COLORS / (theme + ".xml")).write_text(text, encoding="utf-8", newline="\n")
        written.add(theme + ".xml")
    for stale in COLORS.glob("*.xml"):
        if stale.name not in written:
            stale.unlink()
    # The boards' palette: the same table as CSS colours, per mode and accent
    def css(value):
        alpha, rgb = int(value[:2], 16), value[2:]
        if alpha == 255:
            return "#" + rgb
        return "rgba({},{},{},{:.3f})".format(int(rgb[0:2], 16), int(rgb[2:4], 16), int(rgb[4:6], 16), alpha / 255)
    import json
    board = {"modes": {}, "accents": {}}
    for mode in palette.MODES:
        board["modes"][mode] = {name: css(value) for name, value in palette.colours(mode).items()
                                if not name.startswith(("swatch.", "look.", "dark."))}
    for accent in palette.ACCENTS:
        board["accents"][accent] = {mode: "#" + palette.accent_colour(accent, mode) for mode in palette.MODES}
    BOARD_PALETTE.write_text("// Written by tools/skin_assets.py themes from kodyfin.palette (the skin's colour "
                             "themes): do not edit.\nwindow.KODYFIN_THEMES = " + json.dumps(board, indent=1) + ";\n",
                             encoding="utf-8", newline="\n")
    print("colour themes written to", COLORS, "({} files)".format(len(written)))


# ----- the start-up picture (mockups 133 to 135, kodyfin.splash) ---------------------------------

# The add-on icon's K in the display font with a round dot in the accent, alone in the middle of the
# page's ground (Arranque.dc.html): the K at 184 px, its origin at 844 on the baseline at 603 (its cap
# 126.6 px tall, its ink from 859.6 to 1014.4), the dot 36 px wide from 1024 on that baseline, so the
# pair is centred on the screen. The skin's cover over Inicio's first frame (StartupIncludes.xml)
# draws the same two textures at these boxes.
SPLASH_SIZE = (1920, 1080)
SPLASH_FONT, SPLASH_ORIGIN = 184, (844, 603)
SPLASH_K_BOX = (858, 475, 158, 129)  # left, top, width, height: the K's ink and a pixel round it
SPLASH_DOT_BOX = (1024, 567, 36, 36)


def _splash_masks():
    """The K and the dot as L masks of their boxes, drawn at 8x and averaged down."""
    from PIL import ImageFont
    font = ImageFont.truetype(str(FONTS / "Archivo-ExpandedExtraBold.ttf"), SPLASH_FONT * SS)
    left, top, width, height = SPLASH_K_BOX
    big = Image.new("L", (width * SS, height * SS), 0)
    ImageDraw.Draw(big).text(((SPLASH_ORIGIN[0] - left) * SS, (SPLASH_ORIGIN[1] - top) * SS), "K", font=font,
                             fill=255, anchor="ls")
    ink = big.getbbox()
    # The ink keeps a pixel clear on every side, so Kodi's filtering never cuts the edge
    assert ink[0] >= SS and ink[1] >= SS and ink[2] <= (width - 1) * SS and ink[3] <= (height - 1) * SS, ink
    k_mask = big.resize((width, height), Image.BOX)
    size = SPLASH_DOT_BOX[2]
    disc = Image.new("L", (size * SS, size * SS), 0)
    ImageDraw.Draw(disc).ellipse([0, 0, size * SS - 1, size * SS - 1], fill=255)
    return k_mask, disc.resize((size, size), Image.BOX)


def build_splash():
    """The skin's start-up pictures (media/splash/<mode>-<accent>.png, one per mode and accent, which
    service.kodyfin copies to Kodi's special://home/media/splash.png) and the cover's two textures
    (media/splash/k.png and dot.png, white)."""
    from PIL import PngImagePlugin
    palette = _palette()
    from kodyfin import splash
    k_mask, dot_mask = _splash_masks()
    save(white(k_mask), "splash/k.png")
    save(white(dot_mask), "splash/dot.png")
    info = PngImagePlugin.PngInfo()
    info.add_text(splash.KEYWORD, splash.TEXT)
    written = {"k.png", "dot.png"}
    sizes = []
    for mode in palette.MODES:
        for accent in palette.ACCENTS:
            named = palette.colours(mode, accent)
            rgb = {name: tuple(int(named[name][i:i + 2], 16) for i in (2, 4, 6)) for name in ("ground", "text", "accent")}
            image = Image.new("RGB", SPLASH_SIZE, rgb["ground"])
            image.paste(rgb["text"], SPLASH_K_BOX[:2], k_mask)
            image.paste(rgb["accent"], SPLASH_DOT_BOX[:2], dot_mask)
            # A palette of the colours used when they fit one (always, with one ground and two
            # inks): smaller, and quicker for Kodi to read at its start
            pixels = np.asarray(image, dtype=np.uint32)
            codes = (pixels[..., 0] << 16) | (pixels[..., 1] << 8) | pixels[..., 2]
            used, index = np.unique(codes.reshape(-1), return_inverse=True)
            if len(used) <= 256:
                exact = Image.fromarray(index.reshape(codes.shape).astype(np.uint8), "P")
                exact.putpalette([int(code >> shift) & 255 for code in used for shift in (16, 8, 0)])
                assert np.array_equal(np.asarray(exact.convert("RGB")), np.asarray(image))
                image = exact
            name = splash.picture_name(mode, accent)
            path = MEDIA / "splash" / name
            image.save(path, optimize=True, pnginfo=info)
            assert splash.MARK in path.read_bytes()[:splash.HEAD]
            written.add(name)
            sizes.append(path.stat().st_size)
    for stale in (MEDIA / "splash").glob("*.png"):
        if stale.name not in written:
            stale.unlink()
    print("start-up pictures written to", MEDIA / "splash", "({} files, {} to {} KB)".format(
        len(sizes), min(sizes) // 1024, -(-max(sizes) // 1024)))


# ----- the video window's button textures, held while Inicio shows (spec: Performance, Page speed) ------

# Kodi frees a window's textures 5 s after it closes (CGUITextureManager's unused textures) and decodes them
# again as it opens: every button of the video window (the item pages' slots, round and labelled, the grid's
# and the person page's pills) is allocated as the window opens, shown or not, which held an item page's
# opening from Inicio 80 to 150 ms on the PC before its listing was asked for (20 to 40 within 5 s).
# Inicio holds those textures with hidden buttons of its own (Home.xml's PageTextures), so they never
# leave Kodi while the user goes between Inicio and the pages. Written between these marks of Includes.xml.
PAGE_TEXTURES_BEGIN = "  <!-- ===== The video window's button textures: written by tools/skin_assets.py pagetextures ===== -->"
PAGE_TEXTURES_END = "  <!-- ===== end of the video window's button textures ===== -->"
TEXTURE_TAGS = ("texture", "texturefocus", "texturenofocus", "alttexturefocus", "alttexturenofocus", "texturebg",
                "lefttexture", "midtexture", "righttexture", "overlaytexture", "textureslidernib",
                "textureslidernibfocus", "textureradioonfocus", "textureradioofffocus", "textureradioonnofocus",
                "textureradiooffnofocus", "textureradioon", "textureradiooff", "textureslidebar", "texturesliderbar")


def window_textures(name, light):
    """The textures a window's controls other than images name (allocated as the window opens: an image is
    allocated only while shown), outside list layouts, for the dark modes or Claro (light)."""
    import xml.etree.ElementTree as ET
    sys.path.insert(0, str(REPO / "tools"))
    import framecost
    held = framecost.condition_holds

    def holds(condition):
        if condition and "Skin.CurrentColourTheme,white" in condition:
            return condition.lstrip().startswith("!") != light
        return held(condition)
    framecost.condition_holds = holds
    try:
        includes = framecost.includes_of(SKIN / "1080i")
        includes.pop("PageTexturesHeld", None)  # what Inicio holds for the video window is not Inicio's own
        root = ET.parse(SKIN / "1080i" / name).getroot()
        found = set()

        def walk(element):
            for child in element:
                if child.tag in ("itemlayout", "focusedlayout", "content"):
                    continue
                if child.tag == "control" and child.get("type") != "image":
                    for texture in child:
                        if texture.tag in TEXTURE_TAGS and (texture.text or "").strip() and "$" not in texture.text:
                            found.add(texture.text.strip())
                walk(child)
        for element in framecost.expand(root.find("controls"), includes):
            walk(element) if element.tag != "control" else walk(_holder_of(element))
        return found
    finally:
        framecost.condition_holds = held


def _holder_of(element):
    import xml.etree.ElementTree as ET
    holder = ET.Element("controls")
    holder.append(element)
    return holder


def page_textures_block():
    """Includes.xml's PageTextures: for the dark modes and for Claro, a hidden button per two textures the
    video window allocates as it opens and Inicio does not."""
    from xml.sax.saxutils import escape
    lines = [PAGE_TEXTURES_BEGIN]
    for name, light in (("PageTexturesDark", False), ("PageTexturesLight", True)):
        wanted = sorted(window_textures("MyVideoNav.xml", light) - window_textures("Home.xml", light))
        lines += ['  <include name="{}">'.format(name), "    <definition>"]
        for index in range(0, len(wanted), 2):
            pair = wanted[index:index + 2]
            lines.append('      <control type="button"><width>1</width><height>1</height>'
                         '<texturefocus>{}</texturefocus><texturenofocus>{}</texturenofocus></control>'.format(
                             escape(pair[0]), escape(pair[-1])))
        lines += ["    </definition>", "  </include>"]
    lines.append(PAGE_TEXTURES_END)
    return "\n".join(lines)


def build_pagetextures():
    path = SKIN / "1080i" / "Includes.xml"
    text = path.read_text(encoding="utf-8")
    block = page_textures_block()
    if PAGE_TEXTURES_BEGIN in text:
        begin, end = text.index(PAGE_TEXTURES_BEGIN), text.index(PAGE_TEXTURES_END) + len(PAGE_TEXTURES_END)
        text = text[:begin] + block + text[end:]
    else:
        closing = text.rindex("</includes>")
        text = text[:closing] + block + "\n\n" + text[closing:]
    path.write_text(text, encoding="utf-8", newline="\n")
    print("the video window's button textures written to", path.relative_to(REPO))


# ----- Juegos (docs/retro.md, boards 136 to 138): the boxes' masks, the marks of a game with no box ---------

# The rows' box shapes (kodyfin.gamecovers.SHAPES), 300 tall, cut by a mask of their own drawn at their size,
# the posters' radius 12
GAME_SHAPES = {"md": 210, "nes": 216, "gb": 276, "square": 300, "wide": 414, "screen": 400}
GAME_RADIUS = 12
# A game with no box shows its system's kind on its plate: a cartridge, a handheld, a disc, an arcade's
# stick, a pad (the games that are a core of their own) or a computer; and the hero's line of where it was
# left, a floppy (saved) or a plus (not started). Lucide's shapes in 24 units, as the rail's icons.
GAME_MARKS = {
    "cartridge": [("rect", 5, 2, 14, 20, 2), ("rect", 8, 5, 8, 7, 1), ("line", [(9, 17), (9, 19.5)]),
                  ("line", [(12, 17), (12, 19.5)]), ("line", [(15, 17), (15, 19.5)])],
    "handheld": [("rect", 5.5, 2, 13, 20, 2), ("rect", 8, 4.5, 8, 7, 1), ("line", [(8.5, 16), (11.5, 16)]),
                 ("line", [(10, 14.5), (10, 17.5)]), ("circle", 15.5, 15, 0.6), ("circle", 14, 17, 0.6)],
    "disc": [("circle", 12, 12, 9), ("circle", 12, 12, 2.5)],
    "arcade": [("rect", 3, 15, 18, 6, 2), ("line", [(12, 15), (12, 9)]), ("circle", 12, 6, 3),
               ("line", [(6.5, 18), (8.5, 18)])],
    "pad": ICONS["gamepad"],
    "computer": [("rect", 3, 4, 18, 12, 2), ("line", [(12, 16), (12, 20)]), ("line", [(8, 20), (16, 20)])],
}
GAME_LINE_ICONS = {
    "save": [("rect", 4, 4, 16, 16, 2), ("line", [(8, 4), (8, 9), (15, 9), (15, 4)]),
             ("line", [(7.5, 20), (7.5, 14), (16.5, 14), (16.5, 20)])],
    "new": [("line", [(12, 6), (12, 18)]), ("line", [(6, 12), (18, 12)])],
}


def build_games():
    for name, width in GAME_SHAPES.items():
        save(white(rounded_mask(width, 300, GAME_RADIUS)), "masks/game-{}.png".format(name))
    for name, strokes in GAME_MARKS.items():
        save(icon(48, strokes, width=1.6), "games/marks/{}.png".format(name))
    for name, strokes in GAME_LINE_ICONS.items():
        save(icon(24, strokes, width=1.8), "games/{}.png".format(name))
    # The landscape cards' foot (Seguir jugando, Favoritos): the game's name reads on it, whatever the picture
    w, h = CARD_SIZE
    foot = Image.new("L", (1, h), 0)
    for y in range(h):
        share = max(0.0, (y - h * 0.38) / (h * 0.62))
        foot.putpixel((0, y), round(255 * 0.78 * (share ** 1.4)))
    scrim = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    scrim.putalpha(foot.resize((w, h)))
    save(scrim, "scrims/card-foot.png")
    print("Juegos' masks and marks written")
    build_games_xml()


# ----- Juegos' page (GamesIncludes.xml, written by build_games) ----------------------------------------------

# The rows: Seguir jugando and Favoritos (landscape cards), then a slot per system (kodyfin's gamespage.SLOTS)
GAMES_CONTINUE, GAMES_FAVOURITES, GAMES_FIRST_SLOT, GAMES_SLOTS = 7500, 7501, 7510, 10
GAMES_ROW_IDS = [GAMES_CONTINUE, GAMES_FAVOURITES] + [GAMES_FIRST_SLOT + k for k in range(GAMES_SLOTS)]
# Where the rows sit: the first title under the hero's pills, a landscape row 306 below the one before, a
# box row 400
GAMES_FIRST_TOP, GAMES_WIDE_PITCH, GAMES_BOX_PITCH = 500, 306, 400
GAMES_ROW_LIST_GAP = 46  # from a row's title to its cards
GAMES_PILLS = 8350
GAMES_HERO_ROW = "Window(videos).Property(kodyfin.gameshero)"  # the row the hero follows
GAMES_ROW = "Window(videos).Property(kodyfin.gamesrow)"  # the row in focus, for the rows' rise
GAMES_NOT_PILLS = "!ControlGroup({}).HasFocus".format(GAMES_PILLS)


def games_variable(name, field, fallback=""):
    values = "".join('    <value condition="String.IsEqual({},{})">$INFO[Container({}).{}]</value>\n'.format(
        GAMES_HERO_ROW, list_id, list_id, field) for list_id in GAMES_ROW_IDS)
    return '  <variable name="{}">\n{}    <value>{}</value>\n  </variable>\n'.format(name, values, fallback)


def games_expression(name, test):
    """True when the hero's row's focused item passes test (a format with {item}: Container(id).ListItem)."""
    terms = " | ".join("[String.IsEqual({},{}) + {}]".format(GAMES_HERO_ROW, list_id,
                                                           test.format(item="Container({}).ListItem".format(list_id)))
                       for list_id in GAMES_ROW_IDS)
    return '  <expression name="{}">{}</expression>\n'.format(name, terms)


def games_box_layouts(list_id, slot):
    out = []
    for shape, width in GAME_SHAPES.items():
        condition = "String.IsEqual(Container.Property(kodyfin.r{}.shape),{})".format(slot, shape)
        body = ('<include content="GameBoxBody"><param name="width" value="{}"/><param name="inner" value="{}"/>'
                '<param name="shape" value="{}"/></include>').format(width, width - 36, shape)
        out.append('''        <itemlayout width="{lw}" height="324" condition="{c}">
          <control type="group">
            <left>4</left>
            <top>4</top>
            {body}
          </control>
        </itemlayout>
        <focusedlayout width="{lw}" height="324" condition="{c}">
          <control type="group">
            <include content="FocusZoom"><param name="center" value="{cx},154"/></include>
            <control type="group">
              <left>4</left>
              <top>4</top>
              {body}
            </control>
            <control type="image">
              <left>0</left>
              <top>0</top>
              <width>{rw}</width>
              <height>308</height>
              <texture border="18" colordiffuse="text">shapes/ring-r12.png</texture>
              <include>RingFade</include>
              <visible>Control.HasFocus({list_id})</visible>
            </control>
          </control>
        </focusedlayout>
'''.format(lw=width + 24, c=condition, body=body, cx=(width + 8) // 2, rw=width + 8, list_id=list_id))
    return "".join(out)


def games_row_list(list_id, up, down, top, wide, path_var):
    reset = ""
    for key in ("onup", "ondown"):
        reset += ('        <{k} condition="Integer.IsGreater(Container({i}).CurrentItem,1)">Control.Move({i},-$INFO[Container({i}).CurrentItem])</{k}>\n'
                  '        <{k} condition="Integer.IsGreater(Container({i}).CurrentItem,1)">Control.Move({i},1)</{k}>\n'
                  ).format(k=key, i=list_id)
    layouts = '<include content="GameWideLayouts"><param name="list" value="{}"/></include>'.format(list_id) if wide \
        else games_box_layouts(list_id, list_id - GAMES_FIRST_SLOT)
    return '''      <control type="fixedlist" id="{i}">
        <left>164</left>
        <top>{top}</top>
        <width>1756</width>
        <height>{height}</height>
        <orientation>horizontal</orientation>
        <focusposition>0</focusposition>
        <movement>{movement}</movement>
        <scrolltime tween="cubic" easing="out">240</scrolltime>
        <onfocus>SetProperty(kodyfin.gamesrow,{i},videos)</onfocus>
        <onfocus>SetProperty(kodyfin.gameshero,{i},videos)</onfocus>
        <onfocus>ClearProperty(kodyfin.gamesfocus,videos)</onfocus>
{reset}        <onup>{up}</onup>
        <ondown>{down}</ondown>
        <onleft>SetProperty(kodyfin.railfrom,{i},videos)</onleft>
        <onleft>9009</onleft>
        <onright>noop</onright>
        <onback condition="Integer.IsGreater(Container({i}).CurrentItem,1)">Control.Move({i},-$INFO[Container({i}).CurrentItem])</onback>
        <onback condition="Integer.IsGreater(Container({i}).CurrentItem,1)">Control.Move({i},1)</onback>
        <onback condition="!Integer.IsGreater(Container({i}).CurrentItem,1)">9460</onback>
        <onclick>RunPlugin($INFO[Container({i}).ListItem.FileNameAndPath])</onclick>
        <animation effect="fade" start="0" end="100" time="200" condition="Integer.IsGreater(Container({i}).NumItems,0)">Conditional</animation>
{layouts}        <content target="videos">$VAR[{path_var}]</content>
      </control>
'''.format(i=list_id, top=top, height=250 if wide else 324, movement=3 if wide else 2, reset=reset, up=up, down=down,
           layouts=layouts, path_var=path_var)


def build_games_xml():
    lines = ['<?xml version="1.0" encoding="UTF-8"?>\n',
             "<!-- Written by tools/skin_assets.py games: edit it there. Juegos (docs/retro.md, boards 136 to 138 and\n"
             "     146), a page of the video window as Mi lista is (MyListIncludes.xml): its own listing one item, in view\n"
             "     58 out of sight, the plugin's container properties (gamespage.py) and its rows, lists the plugin fills\n"
             "     from ?page=games&row=...: 7500 Seguir jugando and 7501 Favoritos (landscape cards: where the game was\n"
             "     left, else a shot), then 7510 to 7519, a system each (its box in the system's shape, the property\n"
             "     kodyfin.rN.shape picking the row's layouts; a game with no box shows its system's mark and its name).\n"
             "     The hero follows the row last in focus (kodyfin.gameshero); the rows rise so the row in focus sits\n"
             "     under the hero (kodyfin.gamesrow), those above fading, and fall back while the pills have the\n"
             "     focus. Up and Down pass over a row with nothing (a list with no items follows its own navigation)\n"
             "     and put the row left back at its first game. -->\n",
             "<includes>\n\n"]
    # The hero's values, from the row it follows
    for name, field in (("GamesHeroTitle", "ListItem.Label"), ("GamesHeroArt", "ListItem.Art(fanart)"),
                        ("GamesHeroMeta", "ListItem.Property(herometa)"), ("GamesHeroLine", "ListItem.Property(heroline)"),
                        ("GamesHeroSaved", "ListItem.Property(saved)"), ("GamesHeroHint", "ListItem.Property(hint)"),
                        ("GamesHeroBox", "ListItem.Art(box)")):
        lines.append(games_variable(name, field))
    lines.append('  <variable name="GamesHeroSavedIcon">\n'
                 '    <value condition="$EXP[GamesHeroSavedNew]">games/new.png</value>\n'
                 '    <value>games/save.png</value>\n  </variable>\n')
    lines.append(games_expression("GamesHeroSavedNew", "String.IsEqual({item}.Property(savedicon),new)"))
    for size in ("l", "m", "s"):
        lines.append(games_expression("GamesHeroTitle" + size.upper(), "String.IsEqual({item}.Property(titlesize)," + size + ")"))
    lines.append(games_expression("GamesHeroHasArt", "!String.IsEmpty({item}.Art(fanart))"))
    # The hero's box, in its shape, for the landscape rows' games (a system row's cards are their boxes)
    lines.append('  <expression name="GamesHeroWide">[String.IsEqual({0},{1}) | String.IsEqual({0},{2})]</expression>\n'.format(
        GAMES_HERO_ROW, GAMES_CONTINUE, GAMES_FAVOURITES))
    for shape in GAME_SHAPES:
        lines.append(games_expression("GamesHeroShape" + shape.capitalize(),
                                      "String.IsEqual({item}.Property(shape)," + shape + ") + !String.IsEmpty({item}.Art(box))"))
    lines.append('''
  <expression name="GamesOn">String.IsEqual(Container.Property(kodyfin.page),games) + $EXP[PageCurrent]</expression>
  <!-- A row the page lists, unless a deletion left it with nothing on this version of the page (the plugin's
       kodyfin.games.fold.<row>, its version: a page listed anew goes by its own properties again) -->
  <expression name="GamesHasContinue">!String.IsEmpty(Container.Property(kodyfin.ncontinue)) + !String.IsEqual(Window(Home).Property(kodyfin.games.fold.c),Container.Property(kodyfin.v))</expression>
  <expression name="GamesHasFavourites">!String.IsEmpty(Container.Property(kodyfin.nfavourites)) + !String.IsEqual(Window(Home).Property(kodyfin.games.fold.f),Container.Property(kodyfin.v))</expression>
  <!-- A deletion on this version of the page: the rows' counts are their own items' -->
  <expression name="GamesDeleted">String.IsEqual(Window(Home).Property(kodyfin.games.dv),Container.Property(kodyfin.v))</expression>
  <expression name="GamesListed">Integer.IsGreater(Container(58).NumItems,0)</expression>

  <!-- The rows' paths: the page's version in them (kodyfin.rowbase), anew only when what they show changed.
       While another page shows, the last Juegos' (kodyfin.gamesbase, which Timers.xml's gamesbase keeps), so
       the rows keep their games and place; none before Juegos was ever on show. -->
  <variable name="GamesRowBase">
    <value condition="String.IsEqual(Container.Property(kodyfin.page),games)">$INFO[Container.Property(kodyfin.rowbase)]</value>
    <value condition="!String.IsEmpty(Window(videos).Property(kodyfin.gamesbase))">$INFO[Window(videos).Property(kodyfin.gamesbase)]</value>
  </variable>
  <variable name="GamesContinuePath">
    <value condition="String.IsEqual(Container.Property(kodyfin.page),games) + !String.IsEmpty(Container.Property(kodyfin.ncontinue))">$VAR[GamesRowBase]&amp;row=continue&amp;d=$INFO[Window(Home).Property(kodyfin.games.d.c)]</value>
    <value condition="!String.IsEqual(Container.Property(kodyfin.page),games) + !String.IsEmpty(Window(videos).Property(kodyfin.gamesbase))">$VAR[GamesRowBase]&amp;row=continue&amp;d=$INFO[Window(Home).Property(kodyfin.games.d.c)]</value>
  </variable>
  <variable name="GamesFavouritesPath">
    <value condition="String.IsEqual(Container.Property(kodyfin.page),games) + !String.IsEmpty(Container.Property(kodyfin.nfavourites))">$VAR[GamesRowBase]&amp;row=favourites&amp;d=$INFO[Window(Home).Property(kodyfin.games.d.f)]</value>
    <value condition="!String.IsEqual(Container.Property(kodyfin.page),games) + !String.IsEmpty(Window(videos).Property(kodyfin.gamesbase))">$VAR[GamesRowBase]&amp;row=favourites&amp;d=$INFO[Window(Home).Property(kodyfin.games.d.f)]</value>
  </variable>
''')
    lines.append('''  <variable name="GamesFavouritesCount">
    <value condition="$EXP[GamesDeleted]">$INFO[Container({id}).NumItems]</value>
    <value>$INFO[Container.Property(kodyfin.nfavourites)]</value>
  </variable>
'''.format(id=GAMES_FAVOURITES))
    for slot in range(GAMES_SLOTS):
        lines.append('''  <variable name="GamesSlot{k}Path">
    <value condition="String.IsEqual(Container.Property(kodyfin.page),games) + Integer.IsGreater(Container.Property(kodyfin.rows),{k})">$VAR[GamesRowBase]&amp;row=system&amp;n={k}&amp;d=$INFO[Window(Home).Property(kodyfin.games.d.s{k})]</value>
    <value condition="!String.IsEqual(Container.Property(kodyfin.page),games) + !String.IsEmpty(Window(videos).Property(kodyfin.gamesbase))">$VAR[GamesRowBase]&amp;row=system&amp;n={k}&amp;d=$INFO[Window(Home).Property(kodyfin.games.d.s{k})]</value>
  </variable>
  <expression name="GamesSlot{k}Gone">Integer.IsGreater(Container.Property(kodyfin.rows),{k}) + String.IsEqual(Window(Home).Property(kodyfin.games.fold.s{k}),Container.Property(kodyfin.v))</expression>
  <expression name="GamesSlot{k}On">Integer.IsGreater(Container.Property(kodyfin.rows),{k}) + !String.IsEqual(Window(Home).Property(kodyfin.games.fold.s{k}),Container.Property(kodyfin.v))</expression>
  <variable name="GamesSlot{k}Count">
    <value condition="$EXP[GamesDeleted]">$INFO[Container({id}).NumItems]</value>
    <value>$INFO[Container.Property(kodyfin.r{k}.count)]</value>
  </variable>
'''.format(k=slot, id=GAMES_FIRST_SLOT + slot))

    # The hero's pictures, in a layer of their own before the page's group, as Mi lista's (MyListPictures)
    lines.append('''
  <!-- The hero's picture (the game's shot or title screen, kodyfin.gamecovers' hero), its scrims under the
       text, as Mi lista's hero: each hides by its own visible while Juegos is not the page, so Kodi lets the
       picture go; the scrims never fade, the picture fades in by its fadetime once it is ready -->
  <include name="GamesPictures">
    <control type="image">
      <left>520</left>
      <top>0</top>
      <width>1400</width>
      <height>820</height>
      <texture background="true">$VAR[GamesHeroArt]</texture>
      <aspectratio>scale</aspectratio>
      <fadetime>300</fadetime>
      <visible>$EXP[GamesOn] + $EXP[GamesListed]</visible>
      <include>PageClose</include>
    </control>
    <control type="image">
      <left>520</left>
      <top>0</top>
      <width>860</width>
      <height>820</height>
      <texture colordiffuse="ground">scrims/hero-left.png</texture>
      <visible>$EXP[GamesOn] + $EXP[GamesListed]</visible>
    </control>
    <control type="image">
      <left>0</left>
      <top>400</top>
      <width>1920</width>
      <height>420</height>
      <texture colordiffuse="ground">scrims/hero-bottom.png</texture>
      <visible>$EXP[GamesOn] + $EXP[GamesListed]</visible>
    </control>
  </include>
''')
    # The page
    rise = []
    rise.append('<animation effect="slide" end="0,-{p}" time="240" tween="cubic" easing="inout" condition="$EXP[GamesHasContinue] + '
                'Integer.IsGreaterOrEqual({row},{fav}) + {np}">Conditional</animation>'.format(
                    p=GAMES_WIDE_PITCH, row=GAMES_ROW, fav=GAMES_FAVOURITES, np=GAMES_NOT_PILLS))
    rise.append('<animation effect="slide" end="0,-{p}" time="240" tween="cubic" easing="inout" condition="$EXP[GamesHasFavourites] + '
                'Integer.IsGreaterOrEqual({row},{first}) + {np}">Conditional</animation>'.format(
                    p=GAMES_WIDE_PITCH, row=GAMES_ROW, first=GAMES_FIRST_SLOT, np=GAMES_NOT_PILLS))
    for k in range(1, GAMES_SLOTS):
        rise.append('<animation effect="slide" end="0,-{p}" time="240" tween="cubic" easing="inout" condition="'
                    'Integer.IsGreaterOrEqual({row},{id}) + $EXP[GamesSlot{before}On] + {np}">Conditional</animation>'.format(
                        p=GAMES_BOX_PITCH, row=GAMES_ROW, id=GAMES_FIRST_SLOT + k, before=k - 1, np=GAMES_NOT_PILLS))
    rows = []
    # Seguir jugando
    top = GAMES_FIRST_TOP
    rows.append('''      <control type="group">
        <animation effect="fade" start="100" end="0" time="200" condition="!$EXP[GamesHasContinue]">Conditional</animation>
        <include content="FadeAway"><param name="condition" value="Integer.IsGreaterOrEqual({row},{fav}) + {np}"/></include>
        <include content="ListRowTitle">
          <param name="top" value="{t}"/>
          <param name="label" value="$INFO[Container.Property(kodyfin.continue)]"/>
          <param name="count" value=""/>
        </include>
{lst}      </control>
'''.format(row=GAMES_ROW, fav=GAMES_FAVOURITES, np=GAMES_NOT_PILLS, t=top,
           lst=games_row_list(GAMES_CONTINUE, GAMES_PILLS, GAMES_FAVOURITES, top + GAMES_ROW_LIST_GAP, True, "GamesContinuePath")))
    top += GAMES_WIDE_PITCH
    rows.append('''      <control type="group">
        <animation effect="slide" end="0,-{p}" time="240" tween="cubic" easing="inout" condition="!$EXP[GamesHasContinue]">Conditional</animation>
        <animation effect="fade" start="100" end="0" time="200" condition="!$EXP[GamesHasFavourites]">Conditional</animation>
        <include content="FadeAway"><param name="condition" value="Integer.IsGreaterOrEqual({row},{first}) + {np}"/></include>
        <include content="ListRowTitle">
          <param name="top" value="{t}"/>
          <param name="label" value="$INFO[Container.Property(kodyfin.favourites)]"/>
          <param name="count" value="$VAR[GamesFavouritesCount]"/>
        </include>
{lst}      </control>
'''.format(p=GAMES_WIDE_PITCH, row=GAMES_ROW, first=GAMES_FIRST_SLOT, np=GAMES_NOT_PILLS, t=top,
           lst=games_row_list(GAMES_FAVOURITES, GAMES_CONTINUE, GAMES_FIRST_SLOT, top + GAMES_ROW_LIST_GAP, True,
                              "GamesFavouritesPath")))
    top += GAMES_WIDE_PITCH
    slots = []
    for k in range(GAMES_SLOTS):
        list_id = GAMES_FIRST_SLOT + k
        up = GAMES_FAVOURITES if k == 0 else list_id - 1
        down = list_id + 1 if k < GAMES_SLOTS - 1 else "noop"
        slot_top = top + k * GAMES_BOX_PITCH
        slots.append('''        <control type="group">
          <animation effect="fade" start="100" end="0" time="200" condition="!$EXP[GamesSlot{k}On]">Conditional</animation>
{gone}
          <include content="FadeAway"><param name="condition" value="Integer.IsGreaterOrEqual({row},{nxt}) + {np}"/></include>
          <include content="ListRowTitle">
            <param name="top" value="{t}"/>
            <param name="label" value="$INFO[Container.Property(kodyfin.r{k}.title)]"/>
            <param name="count" value="$VAR[GamesSlot{k}Count]"/>
          </include>
{lst}        </control>
'''.format(k=k, row=GAMES_ROW, nxt=list_id + 1, np=GAMES_NOT_PILLS, t=slot_top,
           gone="".join('          <animation effect="slide" end="0,-{p}" time="240" tween="cubic" easing="inout" '
                        'condition="$EXP[GamesSlot{j}Gone]">Conditional</animation>\n'.format(p=GAMES_BOX_PITCH, j=j)
                        for j in range(k)),
           lst=games_row_list(list_id, up, down, slot_top + GAMES_ROW_LIST_GAP, False, "GamesSlot{}Path".format(k))))
    rows.append('''      <control type="group">
        <animation effect="slide" end="0,-{p}" time="240" tween="cubic" easing="inout" condition="!$EXP[GamesHasContinue]">Conditional</animation>
        <animation effect="slide" end="0,-{p}" time="240" tween="cubic" easing="inout" condition="!$EXP[GamesHasFavourites]">Conditional</animation>
{slots}      </control>
'''.format(p=GAMES_WIDE_PITCH, slots="".join(slots)))

    focus_now = "!System.HasActiveModalDialog + !Window.IsVisible(busydialog) + !Window.IsVisible(busydialognocancel)"
    view_focus = "".join(
        '        <onfocus condition="String.IsEqual(Container.Property(kodyfin.firstrow),{i}) + Integer.IsGreater(Container({i}).NumItems,0) + {now}">SetFocus({i})</onfocus>\n'
        .format(i=list_id, now=focus_now) for list_id in (GAMES_CONTINUE, GAMES_FAVOURITES, GAMES_FIRST_SLOT))
    lines.append('''
  <include name="GamesPage">
    <include>GamesPictures</include>
    <control type="group">
      <visible>$EXP[GamesOn]</visible>
      <animation effect="fade" start="0" end="100" time="200">Visible</animation>
      <include>PageClose</include>

      <!-- Juegos with no game: its name, what it holds and where games go; Enviar juegos has the focus -->
      <control type="grouplist">
        <left>168</left>
        <top>104</top>
        <width>1300</width>
        <height>48</height>
        <orientation>horizontal</orientation>
        <itemgap>16</itemgap>
        <usecontrolcoords>true</usecontrolcoords>
        <visible>!$EXP[GamesListed]</visible>
        <control type="label">
          <width>auto</width>
          <height>48</height>
          <aligny>center</aligny>
          <font>heading</font>
          <textcolor>text</textcolor>
          <label>$INFO[Container.Property(kodyfin.title)]</label>
        </control>
        <control type="label">
          <top>5</top>
          <width>auto</width>
          <height>48</height>
          <aligny>center</aligny>
          <font>metasmall</font>
          <textcolor>quiet</textcolor>
          <label>$INFO[Container.Property(kodyfin.count)]</label>
        </control>
      </control>
      <control type="label">
        <left>168</left>
        <top>236</top>
        <width>1600</width>
        <height>36</height>
        <aligny>center</aligny>
        <font>meta</font>
        <textcolor>meta</textcolor>
        <label>$INFO[Container.Property(kodyfin.folder)]</label>
        <visible>!$EXP[GamesListed]</visible>
      </control>

      <!-- The hero: the focused game's name in the display font (three sizes, by its length), its system and
           when it was last played or its licence, its author, where it was left (or that it is not started)
           and what OK does. Kodi sets text lower in its box than CSS: tops 26 px above the board's, as Mi
           lista's. -->
      <control type="group">
        <visible>$EXP[GamesListed]</visible>
        <control type="label">
          <left>168</left>
          <top>94</top>
          <width>1180</width>
          <height>96</height>
          <font>display84</font>
          <textcolor>text</textcolor>
          <label>[UPPERCASE]$VAR[GamesHeroTitle][/UPPERCASE]</label>
          <visible>$EXP[GamesHeroTitleL]</visible>
        </control>
        <control type="label">
          <left>168</left>
          <top>122</top>
          <width>1180</width>
          <height>70</height>
          <font>display60</font>
          <textcolor>text</textcolor>
          <label>[UPPERCASE]$VAR[GamesHeroTitle][/UPPERCASE]</label>
          <visible>$EXP[GamesHeroTitleM]</visible>
        </control>
        <control type="label">
          <left>168</left>
          <top>140</top>
          <width>1180</width>
          <height>52</height>
          <font>display44</font>
          <textcolor>text</textcolor>
          <label>[UPPERCASE]$VAR[GamesHeroTitle][/UPPERCASE]</label>
          <visible>$EXP[GamesHeroTitleS]</visible>
        </control>
        <control type="label">
          <left>168</left>
          <top>214</top>
          <width>1180</width>
          <height>34</height>
          <aligny>center</aligny>
          <font>mono24</font>
          <textcolor>text</textcolor>
          <label>$VAR[GamesHeroMeta]</label>
        </control>
        <control type="label">
          <left>168</left>
          <top>254</top>
          <width>1180</width>
          <height>28</height>
          <aligny>center</aligny>
          <font>mono19</font>
          <textcolor>meta</textcolor>
          <label>$VAR[GamesHeroLine]</label>
        </control>
        <control type="image">
          <left>168</left>
          <top>300</top>
          <width>52</width>
          <height>52</height>
          <texture colordiffuse="panel">masks/circle.png</texture>
        </control>
        <control type="image">
          <left>182</left>
          <top>314</top>
          <width>24</width>
          <height>24</height>
          <texture colordiffuse="text">$VAR[GamesHeroSavedIcon]</texture>
        </control>
        <control type="label">
          <left>236</left>
          <top>300</top>
          <width>1100</width>
          <height>52</height>
          <aligny>center</aligny>
          <font>label</font>
          <textcolor>text</textcolor>
          <label>$VAR[GamesHeroSaved]</label>
        </control>
        <control type="label">
          <left>168</left>
          <top>366</top>
          <width>1180</width>
          <height>24</height>
          <aligny>center</aligny>
          <scroll>false</scroll>
          <font>hint</font>
          <textcolor>meta</textcolor>
          <label>$VAR[GamesHeroHint]</label>
        </control>
''')
    for shape, width in GAME_SHAPES.items():
        if shape == "screen":  # an arcade card's "box" is its screen: the hero's picture already
            continue
        lines.append('''        <control type="image">
          <left>{left}</left>
          <top>120</top>
          <width>{w}</width>
          <height>300</height>
          <texture diffuse="masks/game-{s}.png" background="true">$VAR[GamesHeroBox]</texture>
          <aspectratio scalediffuse="false">scale</aspectratio>
          <fadetime>200</fadetime>
          <visible>$EXP[GamesHeroWide] + $EXP[GamesHeroShape{S}]</visible>
          <animation effect="fade" start="0" end="100" time="200">Visible</animation>
          <animation effect="fade" start="100" end="0" time="160">Hidden</animation>
        </control>
'''.format(left=1824 - width, w=width, s=shape, S=shape.capitalize()))
    lines.append('''      </control>

      <include content="JuegosPills"><param name="top" value="404"/></include>

      <!-- The rows: the row in focus under the hero, the next peeking in; the rows rise as the focus goes
           down (one slide a row passed, all 240 ms in and out, so Up plays the same move back) -->
      <control type="group">
        <visible>$EXP[GamesListed]</visible>
        {rise}
{rows}      </control>

      <!-- The view Kodi needs: one listed item, the page's own, out of sight. As it takes the focus (the
           page opens, the rail's Right) it hands it to the first row with games: at once when that row holds
           them, else Timers.xml's gamesfocus as soon as it can take it. Should no row ever load, any key
           reaches the rail. -->
      <control type="list" id="58">
        <left>-2000</left>
        <top>0</top>
        <width>10</width>
        <height>10</height>
        <viewtype label="31030">list</viewtype>
        <visible>String.IsEqual(Container.Property(kodyfin.page),games)</visible>
        <onfocus condition="String.IsEqual(Window(Home).Property(kodyfin.rail.going),games)">ClearProperty(kodyfin.rail.going,home)</onfocus>
        <onfocus>SetProperty(kodyfin.gameshero,$INFO[Container.Property(kodyfin.firstrow)],videos)</onfocus>
        <onfocus>SetProperty(kodyfin.gamesfocus,$INFO[Container.Property(kodyfin.firstrow)],videos)</onfocus>
{view_focus}        <onup>9004</onup>
        <ondown>9004</ondown>
        <onleft>9004</onleft>
        <onright>9004</onright>
        <itemlayout width="10" height="10"/>
        <focusedlayout width="10" height="10"/>
      </control>
    </control>
  </include>
'''.format(rise="\n        ".join(rise), rows="".join(rows), view_focus=view_focus))

    # The cards
    lines.append('''
  <!-- A system row's card: the game's box in its system's shape (masks/game-*.png, at their size); with no box,
       a plate in the page's own look with the system's mark, the game's name and the system's -->
  <include name="GameBoxBody">
    <param name="width"/>
    <param name="inner"/>
    <param name="shape"/>
    <definition>
      <control type="group">
        <visible>String.IsEqual(ListItem.Property(boxless),true)</visible>
        <control type="image">
          <width>$PARAM[width]</width>
          <height>300</height>
          <texture border="14" colordiffuse="card">shapes/r12.png</texture>
        </control>
        <control type="image">
          <left>18</left>
          <top>18</top>
          <width>40</width>
          <height>40</height>
          <texture colordiffuse="quiet">$INFO[ListItem.Property(mark)]</texture>
        </control>
        <control type="textbox">
          <left>18</left>
          <top>76</top>
          <width>$PARAM[inner]</width>
          <height>168</height>
          <font>display22</font>
          <textcolor>text</textcolor>
          <label>[UPPERCASE]$INFO[ListItem.Label][/UPPERCASE]</label>
        </control>
        <control type="label">
          <left>18</left>
          <top>256</top>
          <width>$PARAM[inner]</width>
          <height>24</height>
          <aligny>center</aligny>
          <scroll>false</scroll>
          <font>eyebrow</font>
          <textcolor>quiet</textcolor>
          <label>[UPPERCASE]$INFO[ListItem.Property(systemname)][/UPPERCASE]</label>
        </control>
      </control>
      <control type="image">
        <width>$PARAM[width]</width>
        <height>300</height>
        <texture diffuse="masks/game-$PARAM[shape].png" background="true">$INFO[ListItem.Art(box)]</texture>
        <aspectratio scalediffuse="false">scale</aspectratio>
        <visible>!String.IsEqual(ListItem.Property(boxless),true)</visible>
      </control>
    </definition>
  </include>

  <!-- Seguir jugando's and Favoritos' card (board 136): where the game was left (Kodi's picture of its save),
       else a shot of it, its name over the picture's foot; with no picture, the plate with its system's mark
       and its name. Under it, its system and when it was played. -->
  <include name="GameWideBody">
    <control type="group">
      <visible>String.IsEqual(ListItem.Property(pictureless),true)</visible>
      <control type="image">
        <width>352</width>
        <height>198</height>
        <texture border="16" colordiffuse="card">shapes/r14.png</texture>
      </control>
      <control type="image">
        <left>18</left>
        <top>18</top>
        <width>40</width>
        <height>40</height>
        <texture colordiffuse="quiet">$INFO[ListItem.Property(mark)]</texture>
      </control>
    </control>
    <control type="group">
      <visible>!String.IsEqual(ListItem.Property(pictureless),true)</visible>
      <control type="image">
        <width>352</width>
        <height>198</height>
        <texture diffuse="masks/card.png" background="true">$INFO[ListItem.Art(landscape)]</texture>
        <aspectratio scalediffuse="false">scale</aspectratio>
      </control>
      <control type="image">
        <width>352</width>
        <height>198</height>
        <texture diffuse="masks/card.png">scrims/card-foot.png</texture>
      </control>
    </control>
    <control type="label">
      <left>18</left>
      <top>148</top>
      <width>316</width>
      <height>36</height>
      <aligny>center</aligny>
      <scroll>false</scroll>
      <font>display22</font>
      <textcolor>white</textcolor>
      <label>[UPPERCASE]$INFO[ListItem.Label][/UPPERCASE]</label>
      <visible>!String.IsEqual(ListItem.Property(pictureless),true)</visible>
    </control>
    <control type="label">
      <left>18</left>
      <top>148</top>
      <width>316</width>
      <height>36</height>
      <aligny>center</aligny>
      <scroll>false</scroll>
      <font>display22</font>
      <textcolor>text</textcolor>
      <label>[UPPERCASE]$INFO[ListItem.Label][/UPPERCASE]</label>
      <visible>String.IsEqual(ListItem.Property(pictureless),true)</visible>
    </control>
    <control type="label">
      <left>0</left>
      <top>210</top>
      <width>352</width>
      <height>26</height>
      <scroll>false</scroll>
      <font>caption</font>
      <textcolor>body</textcolor>
      <label>$INFO[ListItem.Property(meta)]</label>
    </control>
  </include>
  <include name="GameWideLayouts">
    <param name="list"/>
    <definition>
      <itemlayout width="376" height="250">
        <control type="group">
          <left>4</left>
          <top>4</top>
          <include>GameWideBody</include>
        </control>
      </itemlayout>
      <focusedlayout width="376" height="250">
        <control type="group">
          <include content="FocusZoom"><param name="center" value="180,103"/></include>
          <control type="group">
            <left>4</left>
            <top>4</top>
            <include>GameWideBody</include>
          </control>
          <control type="image">
            <left>0</left>
            <top>0</top>
            <width>360</width>
            <height>206</height>
            <texture border="20" colordiffuse="text">shapes/ring-r14.png</texture>
            <include>RingFade</include>
            <visible>Control.HasFocus($PARAM[list])</visible>
          </control>
        </control>
      </focusedlayout>
    </definition>
  </include>

  <!-- Mando (Custom_1136_Pad.xml): its buttons say what fits the state first (a pad connected: its button
       setup; none: Android's pairing), and a step of the pairing: its number in a disc, its words beside -->
  <variable name="PadFirstLabel">
    <value condition="!String.IsEmpty(Window(Home).Property(kodyfin.pad))">$LOCALIZE[31885]</value>
    <value>$LOCALIZE[31884]</value>
  </variable>
  <variable name="PadSecondLabel">
    <value condition="!String.IsEmpty(Window(Home).Property(kodyfin.pad))">$LOCALIZE[31888]</value>
    <value>$LOCALIZE[31885]</value>
  </variable>
  <include name="PadStep">
    <param name="top"/>
    <param name="number"/>
    <param name="label"/>
    <definition>
      <control type="image">
        <left>48</left>
        <top>$PARAM[top]</top>
        <width>44</width>
        <height>44</height>
        <texture colordiffuse="panel">masks/circle.png</texture>
      </control>
      <control type="label">
        <left>48</left>
        <top>$PARAM[top]</top>
        <width>44</width>
        <height>44</height>
        <align>center</align>
        <aligny>center</aligny>
        <font>mono22</font>
        <textcolor>text</textcolor>
        <label>$NUMBER[$PARAM[number]]</label>
      </control>
      <control type="textbox">
        <left>112</left>
        <top>$PARAM[top]</top>
        <width>740</width>
        <height>80</height>
        <font>body24</font>
        <textcolor>body</textcolor>
        <label>$PARAM[label]</label>
      </control>
    </definition>
  </include>

</includes>
''')
    path = SKIN / "1080i" / "GamesIncludes.xml"
    path.write_text("".join(lines), encoding="utf-8", newline="\n")
    print("Juegos' page written to", path.relative_to(REPO))


# ----- En directo's page and the player's strip (LiveIncludes.xml, written by build_live) ------------------

# A row per category (kodyfin.livetv.CATEGORIES; the plugin's livepage.SLOTS), landscape cards as on Inicio
# (CardLayouts: the programme on now, the channel's logo, its progress), the row in focus right under the hero
LIVE_FIRST_ROW, LIVE_SLOTS = 7600, 14
LIVE_ROW_IDS = [LIVE_FIRST_ROW + k for k in range(LIVE_SLOTS)]
LIVE_VIEW = 59  # the page's own item, out of sight (as Mi lista's 57 and Juegos' 58)
LIVE_TO_FIRST = 9950  # Back on a row below the first: the first row's first channel
LIVE_FIRST_TOP, LIVE_PITCH, LIVE_ROW_LIST_GAP = 500, 320, 48
LIVE_HERO_ROW = "Window(videos).Property(kodyfin.livehero)"  # the row the hero follows
LIVE_ROW = "Window(videos).Property(kodyfin.liverow)"  # the row in focus, for the rows' rise
# The player's strip (VideoOSD.xml's live branch): a wrapping list of the lineup, the channel playing first
LIVE_STRIP = 9480


def live_variable(name, field, fallback=""):
    values = "".join('    <value condition="String.IsEqual({},{})">$INFO[Container({}).{}]</value>\n'.format(
        LIVE_HERO_ROW, list_id, list_id, field) for list_id in LIVE_ROW_IDS)
    return '  <variable name="{}">\n{}    <value>{}</value>\n  </variable>\n'.format(name, values, fallback)


def live_expression(name, test):
    terms = " | ".join("[String.IsEqual({},{}) + {}]".format(LIVE_HERO_ROW, list_id,
                                                           test.format(item="Container({}).ListItem".format(list_id)))
                       for list_id in LIVE_ROW_IDS)
    return '  <expression name="{}">{}</expression>\n'.format(name, terms)


def live_row(slot):
    list_id = LIVE_ROW_IDS[slot]
    top = LIVE_FIRST_TOP + slot * LIVE_PITCH
    up = LIVE_ROW_IDS[slot - 1] if slot else "noop"
    down = LIVE_ROW_IDS[slot + 1] if slot + 1 < LIVE_SLOTS else "noop"
    reset = ""
    for key in ("onup", "ondown"):
        reset += ('          <{k} condition="Integer.IsGreater(Container({i}).CurrentItem,1)">'
                  'Control.Move({i},-$INFO[Container({i}).CurrentItem])</{k}>\n'
                  '          <{k} condition="Integer.IsGreater(Container({i}).CurrentItem,1)">'
                  'Control.Move({i},1)</{k}>\n').format(k=key, i=list_id)
    if slot:
        back = ('          <onback condition="!Integer.IsGreater(Container({i}).CurrentItem,1)">{to}</onback>\n'
                .format(i=list_id, to=LIVE_TO_FIRST))
    else:
        back = ('          <onback condition="!Integer.IsGreater(Container({i}).CurrentItem,1)">'
                'SetProperty(kodyfin.railfrom,{i},videos)</onback>\n'
                '          <onback condition="!Integer.IsGreater(Container({i}).CurrentItem,1)">9009</onback>\n'
                .format(i=list_id))
    return '''      <control type="group">
        <animation effect="fade" start="100" end="0" time="0" condition="String.IsEmpty(Container.Property(kodyfin.r{s}.title))">Conditional</animation>
        <include content="FadeAway"><param name="condition" value="Integer.IsGreaterOrEqual({row},{nxt})"/></include>
        <include content="ListRowTitle">
          <param name="top" value="{top}"/>
          <param name="label" value="$INFO[Container.Property(kodyfin.r{s}.title)]"/>
          <param name="count" value="$INFO[Container.Property(kodyfin.r{s}.count)]"/>
        </include>
        <control type="fixedlist" id="{i}">
          <left>164</left>
          <top>{ltop}</top>
          <width>1756</width>
          <height>274</height>
          <orientation>horizontal</orientation>
          <focusposition>0</focusposition>
          <movement>3</movement>
          <scrolltime tween="cubic" easing="out">240</scrolltime>
          <onfocus>SetProperty(kodyfin.liverow,{i},videos)</onfocus>
          <onfocus>SetProperty(kodyfin.livehero,{i},videos)</onfocus>
          <onfocus>ClearProperty(kodyfin.livefocus,videos)</onfocus>
{reset}          <onup>{up}</onup>
          <ondown>{down}</ondown>
          <onleft>SetProperty(kodyfin.railfrom,{i},videos)</onleft>
          <onleft>9009</onleft>
          <onright>noop</onright>
          <onback condition="Integer.IsGreater(Container({i}).CurrentItem,1)">Control.Move({i},-$INFO[Container({i}).CurrentItem])</onback>
          <onback condition="Integer.IsGreater(Container({i}).CurrentItem,1)">Control.Move({i},1)</onback>
{back}          <onclick>RunPlugin($INFO[Container({i}).ListItem.FileNameAndPath])</onclick>
          <animation effect="fade" start="0" end="100" time="200" condition="Integer.IsGreater(Container({i}).NumItems,0)">Conditional</animation>
          <include content="CardLayouts"><param name="list" value="{i}"/></include>
          <content target="videos">$INFO[Container.Property(kodyfin.r{s}.path)]</content>
        </control>
      </control>
'''.format(s=slot, i=list_id, row=LIVE_ROW, nxt=list_id + 1, top=top, ltop=top + LIVE_ROW_LIST_GAP, reset=reset,
           up=up, down=down, back=back)


def live_strip_layout(focused):
    """A channel in the player's strip: its logo on a plate, the programme on now and how long is left, the
    programme's progress; the channel playing marked by the accent's dot. Focused: the white plate, zoomed."""
    ink, sub, plate = ("dark.ink", "dark.inksub", "dark.text") if focused else ("dark.text", "dark.meta", "dark.panel")
    zoom = '\n          <include content="FocusZoom"><param name="center" value="300,56"/></include>' if focused else ""
    return '''          <control type="group">{zoom}
            <control type="image">
              <left>4</left>
              <top>4</top>
              <width>592</width>
              <height>104</height>
              <texture border="14" colordiffuse="{plate}">shapes/r14.png</texture>
            </control>
            <control type="image">
              <left>20</left>
              <top>16</top>
              <width>144</width>
              <height>80</height>
              <texture background="true">$INFO[ListItem.Art(thumb)]</texture>
              <aspectratio>keep</aspectratio>
            </control>
            <control type="label">
              <left>184</left>
              <top>18</top>
              <width>376</width>
              <height>34</height>
              <aligny>center</aligny>
              <scroll>false</scroll>
              <font>label</font>
              <textcolor>{ink}</textcolor>
              <label>$INFO[ListItem.Label]</label>
            </control>
            <control type="label">
              <left>184</left>
              <top>54</top>
              <width>376</width>
              <height>28</height>
              <aligny>center</aligny>
              <scroll>false</scroll>
              <font>osdmeta</font>
              <textcolor>{sub}</textcolor>
              <label>$INFO[ListItem.Property(channel)]$INFO[ListItem.Property(remaining), · ]</label>
            </control>
            <control type="image">
              <left>184</left>
              <top>88</top>
              <width>376</width>
              <height>6</height>
              <texture border="3" colordiffuse="dark.herotrack">shapes/bar.png</texture>
              <visible>Integer.IsGreater(ListItem.PercentPlayed,0)</visible>
            </control>
            <control type="progress">
              <left>184</left>
              <top>88</top>
              <width>376</width>
              <height>6</height>
              <texturebg border="3" colordiffuse="clear">shapes/bar.png</texturebg>
              <midtexture border="3" colordiffuse="dark.accent">shapes/bar.png</midtexture>
              <info>ListItem.PercentPlayed</info>
              <visible>Integer.IsGreaterOrEqual(ListItem.PercentPlayed,2)</visible>
            </control>
            <control type="image">
              <left>568</left>
              <top>48</top>
              <width>14</width>
              <height>14</height>
              <texture colordiffuse="dark.accent">shapes/dot.png</texture>
              <visible>String.IsEqual(ListItem.Property(key),Window(Home).Property(kodyfin.live.key))</visible>
            </control>
          </control>
'''.format(zoom=zoom, plate=plate, ink=ink, sub=sub)


LIVE_HEAD = '''<?xml version="1.0" encoding="UTF-8"?>
<!-- Written by tools/skin_assets.py live: edit it there. En directo (spec: En directo; the plugin's
     livepage.py, kodyfin.livetv): Pluto TV's and Samsung TV Plus' free channels in Kodyfin's look.
     - The page (?page=live in the video window, as Juegos): a hero for the channel in focus (what is on
       now, its picture, the channel's logo, when it ends and what comes next), then a row per category
       of landscape cards (CardLayouts: the programme's picture, the channel's logo, its progress). The
       row in focus sits right under the hero (kodyfin.liverow), those above fading. OK plays the
       channel (RunPlugin: ?action=playlive). Left at a first card reaches the rail; Back goes to the
       row's first card, then to the first row's, then to the rail.
     - The player's strip (VideoOSD.xml's live branch, LiveOsd): Up or Down in full screen opens the
       OSD on it, the channel playing in focus; Up and Down walk the lineup, wrapping round, and the
       channel in focus starts a second after the last key (Timers.xml's livezap), or at once with OK.
       Beside it, what is on it now and next. -->
<includes>
  <expression name="LiveOn">String.IsEqual(Container.Property(kodyfin.page),live) + $EXP[PageCurrent]</expression>
  <expression name="LiveListed">Integer.IsGreater(Container({view}).NumItems,0)</expression>
  <!-- A channel plays (the plugin's kodyfin.live.key, which service.kodyfin clears once it no longer does) -->
  <expression name="PlayerLive">!String.IsEmpty(Window(Home).Property(kodyfin.live.key))</expression>
'''

LIVE_PAGE = '''
  <!-- The hero's picture under its scrims, as Juegos' (one masked layer: scrims stay whole) -->
  <include name="LivePictures">
    <control type="image">
      <left>520</left>
      <top>0</top>
      <width>1400</width>
      <height>820</height>
      <texture background="true">$VAR[LiveHeroArt]</texture>
      <aspectratio>scale</aspectratio>
      <fadetime>300</fadetime>
      <visible>$EXP[LiveOn] + $EXP[LiveListed]</visible>
      <include>PageClose</include>
    </control>
    <control type="image">
      <left>520</left>
      <top>0</top>
      <width>860</width>
      <height>820</height>
      <texture colordiffuse="ground">scrims/hero-left.png</texture>
      <visible>$EXP[LiveOn] + $EXP[LiveListed]</visible>
    </control>
    <control type="image">
      <left>0</left>
      <top>400</top>
      <width>1920</width>
      <height>420</height>
      <texture colordiffuse="ground">scrims/hero-bottom.png</texture>
      <visible>$EXP[LiveOn] + $EXP[LiveListed]</visible>
    </control>
  </include>

  <include name="LivePage">
    <include>LivePictures</include>
    <control type="group">
      <visible>$EXP[LiveOn]</visible>
      <animation effect="fade" start="0" end="100" time="200">Visible</animation>
      <include>PageClose</include>

      <!-- No channel yet (the guide on its way, or both services off in Ajustes): the page's name and why -->
      <control type="group">
        <visible>!$EXP[LiveListed]</visible>
        <control type="label">
          <left>168</left>
          <top>104</top>
          <width>1300</width>
          <height>48</height>
          <aligny>center</aligny>
          <font>heading</font>
          <textcolor>text</textcolor>
          <label>$INFO[Container.Property(kodyfin.title)]</label>
        </control>
        <control type="label">
          <left>168</left>
          <top>176</top>
          <width>1300</width>
          <height>36</height>
          <aligny>center</aligny>
          <font>meta</font>
          <textcolor>meta</textcolor>
          <label>$INFO[Container.Property(kodyfin.count)]</label>
        </control>
      </control>

      <!-- The hero: the channel's logo and the row's category, the programme's name in the display font
           (three sizes, by its length), its channel, times and what is left, what comes next, its plot -->
      <control type="group">
        <visible>$EXP[LiveListed]</visible>
        <control type="grouplist">
          <left>168</left>
          <top>92</top>
          <width>1100</width>
          <height>48</height>
          <orientation>horizontal</orientation>
          <itemgap>16</itemgap>
          <usecontrolcoords>true</usecontrolcoords>
          <control type="image">
            <width>160</width>
            <height>48</height>
            <texture background="true">$VAR[LiveHeroLogo]</texture>
            <aspectratio align="left">keep</aspectratio>
            <visible>$EXP[LiveHeroHasLogo]</visible>
          </control>
          <control type="label">
            <width>auto</width>
            <height>48</height>
            <aligny>center</aligny>
            <font>metasmall</font>
            <textcolor>accent</textcolor>
            <label>[UPPERCASE]$LOCALIZE[31930][/UPPERCASE]</label>
          </control>
          <control type="label">
            <width>auto</width>
            <height>48</height>
            <aligny>center</aligny>
            <font>metasmall</font>
            <textcolor>quiet</textcolor>
            <label>$VAR[LiveHeroCategory]</label>
          </control>
        </control>
        <control type="label">
          <left>168</left>
          <top>140</top>
          <width>1180</width>
          <height>96</height>
          <font>display84</font>
          <textcolor>text</textcolor>
          <label>$VAR[LiveHeroTitle]</label>
          <visible>$EXP[LiveHeroTitleL]</visible>
        </control>
        <control type="label">
          <left>168</left>
          <top>164</top>
          <width>1180</width>
          <height>70</height>
          <font>display60</font>
          <textcolor>text</textcolor>
          <label>$VAR[LiveHeroTitle]</label>
          <visible>$EXP[LiveHeroTitleM]</visible>
        </control>
        <control type="label">
          <left>168</left>
          <top>182</top>
          <width>1180</width>
          <height>52</height>
          <font>display44</font>
          <textcolor>text</textcolor>
          <label>$VAR[LiveHeroTitle]</label>
          <visible>$EXP[LiveHeroTitleS]</visible>
        </control>
        <control type="label">
          <left>168</left>
          <top>252</top>
          <width>1300</width>
          <height>34</height>
          <aligny>center</aligny>
          <scroll>false</scroll>
          <font>meta</font>
          <textcolor>body</textcolor>
          <label>$VAR[LiveHeroMeta]</label>
        </control>
        <include content="UpcomingLine">
          <param name="top" value="296"/>
          <param name="line" value="$VAR[LiveHeroNext]"/>
          <param name="reference" value="$VAR[LiveHeroNextAt]"/>
          <param name="visible" value="$EXP[LiveHeroHasNext]"/>
        </include>
        <control type="textbox">
          <left>168</left>
          <top>296</top>
          <width>860</width>
          <height>120</height>
          <font>body</font>
          <textcolor>body</textcolor>
          <label>$VAR[LiveHeroPlot]</label>
          <animation effect="slide" end="0,48" time="0" condition="$EXP[LiveHeroHasNext]">Conditional</animation>
        </control>
      </control>

      <!-- The rows: the row in focus rises to the first row's place, those above it fading; a slot with no
           category stays folded (its path empty, so Up and Down pass it by its own navigation) -->
      <control type="group">
'''

LIVE_VIEW_XML = '''      </control>

      <!-- Back on a row below the first: the first row's first channel. A relay, as a row that put itself back
           at its first card would then read as one already there -->
      <control type="button" id="{to}">
        <visible allowhiddenfocus="true">false</visible>
        <onfocus>SetFocus({first},0,absolute)</onfocus>
      </control>

      <!-- The view Kodi needs: the page's own item, out of sight. As it takes the focus (the page opens, Back
           from the player) the rows go back to their first channels and the first row takes the focus, at once
           when it holds channels, else from a skin timer (Timers.xml's livefocus) once it holds them or loads
           them. Should no row ever load, any key reaches the rail. -->
      <control type="list" id="{view}">
        <left>-2000</left>
        <top>0</top>
        <width>10</width>
        <height>10</height>
        <viewtype label="31030">list</viewtype>
        <visible>String.IsEqual(Container.Property(kodyfin.page),live)</visible>
        <onfocus condition="String.IsEqual(Window(Home).Property(kodyfin.rail.going),live)">ClearProperty(kodyfin.rail.going,home)</onfocus>
'''

LIVE_VIEW_END = '''        <onfocus>SetProperty(kodyfin.livefocus,{first},videos)</onfocus>
        <onfocus>SetProperty(kodyfin.livehero,{first},videos)</onfocus>
        <onfocus>SetProperty(kodyfin.liverow,{first},videos)</onfocus>
        <onfocus condition="!System.HasActiveModalDialog + Integer.IsGreater(Container({first}).NumItems,0)">SetFocus({first})</onfocus>
        <onup>9009</onup>
        <ondown>9009</ondown>
        <onleft>9009</onleft>
        <onright>9009</onright>
        <itemlayout width="10" height="10"/>
        <focusedlayout width="10" height="10"/>
      </control>
    </control>
  </include>
'''

LIVE_OSD = '''
  <!-- ===== The player's live look (VideoOSD.xml) ===== -->
  <!-- The OSD over a channel: the top band names what is on the channel in focus, the strip of channels on
       the left (the one playing first: Up and Down walk round it), and beside the channel in focus what is on
       now and what comes next. A channel in focus that is not the one playing starts a second after the last
       key (Timers.xml's livezap), or at once with OK. Back closes the OSD; Back again stops, as for any video. -->
  <include name="LiveOsd">
    <control type="group">
      <visible>$EXP[PlayerLive]</visible>
      <control type="image">
        <left>0</left>
        <top>0</top>
        <width>1920</width>
        <height>280</height>
        <texture>osd/scrim-top.png</texture>
      </control>
      <control type="image">
        <left>0</left>
        <top>0</top>
        <width>1180</width>
        <height>1080</height>
        <texture colordiffuse="dark.ground">scrims/pause-left.png</texture>
      </control>
      <control type="grouplist">
        <left>96</left>
        <top>58</top>
        <width>1300</width>
        <height>36</height>
        <orientation>horizontal</orientation>
        <itemgap>12</itemgap>
        <usecontrolcoords>true</usecontrolcoords>
        <control type="image">
          <top>11</top>
          <width>14</width>
          <height>14</height>
          <texture colordiffuse="dark.accent">shapes/dot.png</texture>
        </control>
        <control type="label">
          <width>auto</width>
          <height>36</height>
          <aligny>center</aligny>
          <font>osdmeta</font>
          <textcolor>dark.accent</textcolor>
          <label>[UPPERCASE]$LOCALIZE[31930][/UPPERCASE]</label>
        </control>
        <control type="label">
          <width>auto</width>
          <height>36</height>
          <aligny>center</aligny>
          <font>osdmeta</font>
          <textcolor>dark.meta</textcolor>
          <label>$INFO[Container({strip}).ListItem.Property(channel)]</label>
        </control>
      </control>
      <control type="label">
        <left>96</left>
        <top>96</top>
        <width>1300</width>
        <height>52</height>
        <aligny>center</aligny>
        <font>display44</font>
        <textcolor>dark.text</textcolor>
        <label>$INFO[Container({strip}).ListItem.Label]</label>
      </control>
      <control type="label">
        <left>96</left>
        <top>150</top>
        <width>1300</width>
        <height>32</height>
        <aligny>center</aligny>
        <font>meta</font>
        <textcolor>dark.body</textcolor>
        <label>$INFO[Container({strip}).ListItem.Property(times)]$INFO[Container({strip}).ListItem.Property(remaining), · ]</label>
      </control>
      <control type="label">
        <right>96</right>
        <top>70</top>
        <width>400</width>
        <height>40</height>
        <align>right</align>
        <aligny>center</aligny>
        <font>clock</font>
        <textcolor>dark.clock</textcolor>
        <label>$INFO[System.Time(hh:mm)]</label>
      </control>

      <!-- The strip: six channels and a half show, the one in focus third -->
      <control type="wraplist" id="{strip}">
        <left>92</left>
        <top>236</top>
        <width>608</width>
        <height>844</height>
        <orientation>vertical</orientation>
        <focusposition>2</focusposition>
        <scrolltime tween="cubic" easing="out">200</scrolltime>
        <onleft>noop</onleft>
        <onright>noop</onright>
        <onclick>RunPlugin($INFO[Container({strip}).ListItem.FileNameAndPath])</onclick>
        <itemlayout width="608" height="120">
{item}        </itemlayout>
        <focusedlayout width="608" height="120">
{focused}        </focusedlayout>
        <content target="videos">plugin://plugin.video.kodyfin/?row=livestrip&amp;ch=$INFO[Window(Home).Property(kodyfin.live.at)]&amp;from=$INFO[Window(Home).Property(kodyfin.live.from)]&amp;v=$INFO[Window(Home).Property(kodyfin.live.v)]</content>
      </control>

      <!-- What is on the channel in focus, beside it on a panel of the player's: the plot, and what comes next -->
      <control type="image">
        <left>732</left>
        <top>452</top>
        <width>656</width>
        <height>292</height>
        <texture border="22" colordiffuse="dark.panel">shapes/r22.png</texture>
        <visible>!String.IsEmpty(Container({strip}).ListItem.Property(plot)) | !String.IsEmpty(Container({strip}).ListItem.Property(upcoming))</visible>
      </control>
      <control type="group">
        <left>760</left>
        <top>476</top>
        <visible>!String.IsEmpty(Container({strip}).ListItem.Property(plot)) | !String.IsEmpty(Container({strip}).ListItem.Property(upcoming))</visible>
        <control type="textbox">
          <left>0</left>
          <top>0</top>
          <width>600</width>
          <height>156</height>
          <font>body</font>
          <textcolor>dark.body</textcolor>
          <label>$INFO[Container({strip}).ListItem.Property(plot)]</label>
        </control>
        <control type="label">
          <left>0</left>
          <top>176</top>
          <width>600</width>
          <height>32</height>
          <aligny>center</aligny>
          <scroll>false</scroll>
          <font>meta</font>
          <textcolor>dark.text</textcolor>
          <label>$INFO[Container({strip}).ListItem.Property(upcoming)]</label>
        </control>
        <control type="label">
          <left>0</left>
          <top>210</top>
          <width>600</width>
          <height>28</height>
          <aligny>center</aligny>
          <font>osdmeta</font>
          <textcolor>dark.meta</textcolor>
          <label>$INFO[Container({strip}).ListItem.Property(nextat)]</label>
        </control>
      </control>
    </control>
  </include>
</includes>
'''


def build_live_xml():
    out = [LIVE_HEAD.replace("{view}", str(LIVE_VIEW))]
    for name, field in (("LiveHeroArt", "ListItem.Art(fanart)"), ("LiveHeroLogo", "ListItem.Art(cardlogo)"),
                        ("LiveHeroTitle", "ListItem.Label"), ("LiveHeroMeta", "ListItem.Property(meta)"),
                        ("LiveHeroPlot", "ListItem.Property(plot)"), ("LiveHeroNext", "ListItem.Property(upcoming)"),
                        ("LiveHeroNextAt", "ListItem.Property(upcomingref)"),
                        ("LiveHeroCategory", "ListItem.Property(category)")):
        out.append(live_variable(name, field))
    for name, test in (("LiveHeroTitleL", "String.IsEqual({item}.Property(titlesize),l)"),
                       ("LiveHeroTitleM", "String.IsEqual({item}.Property(titlesize),m)"),
                       ("LiveHeroTitleS", "String.IsEqual({item}.Property(titlesize),s)"),
                       ("LiveHeroHasNext", "!String.IsEmpty({item}.Property(upcoming))"),
                       ("LiveHeroHasLogo", "!String.IsEmpty({item}.Art(cardlogo))")):
        out.append(live_expression(name, test))
    out.append(LIVE_PAGE)
    for slot in range(1, LIVE_SLOTS):
        out.append('        <animation effect="slide" end="0,-{p}" time="240" tween="cubic" easing="inout" '
                   'condition="Integer.IsGreaterOrEqual({row},{i})">Conditional</animation>\n'.format(
                       p=LIVE_PITCH, row=LIVE_ROW, i=LIVE_ROW_IDS[slot]))
    for slot in range(LIVE_SLOTS):
        out.append(live_row(slot))
    out.append(LIVE_VIEW_XML.replace("{to}", str(LIVE_TO_FIRST)).replace("{first}", str(LIVE_FIRST_ROW))
               .replace("{view}", str(LIVE_VIEW)))
    for list_id in LIVE_ROW_IDS:
        out.append(('        <onfocus condition="Integer.IsGreater(Container({i}).CurrentItem,1)">'
                    'Control.Move({i},-$INFO[Container({i}).CurrentItem])</onfocus>\n'
                    '        <onfocus condition="Integer.IsGreater(Container({i}).CurrentItem,1)">'
                    'Control.Move({i},1)</onfocus>\n').format(i=list_id))
    out.append(LIVE_VIEW_END.replace("{first}", str(LIVE_FIRST_ROW)))
    out.append(LIVE_OSD.replace("{strip}", str(LIVE_STRIP)).replace("{item}", live_strip_layout(False))
               .replace("{focused}", live_strip_layout(True)))
    path = SKIN / "1080i" / "LiveIncludes.xml"
    path.write_text("".join(out), encoding="utf-8", newline="\n")
    print("wrote", path.relative_to(REPO))


def build_live():
    save(icon(RAIL_ICON, ICONS["broadcast"], width=RAIL_STROKE), "rail/live.png")
    save(path_icon(26, SECTION_ICONS["live"], 1.8), "settings/section-live.png")
    build_live_xml()


def main():
    steps = sys.argv[1:] or ["fonts", "textures", "fallbacks", "metrics", "layouts", "rows", "player", "person", "grid",
                             "mylist", "sources", "settings", "skips", "setup", "rating", "discovery", "inicio", "ai",
                             "recap",
                             "notifications", "apps", "weather", "themes", "splash", "light", "pagetextures"]
    for step in steps:
        {"fonts": build_fonts, "textures": build_textures, "fallbacks": build_fallbacks,
         "metrics": build_metrics, "layouts": build_layouts, "rows": build_rows, "player": build_player,
         "search": build_search, "person": build_person, "tmdb": build_tmdb_logo, "grid": build_grid,
         "mylist": build_mylist, "sources": build_sources, "rail": build_rail, "settings": build_settings,
         "skips": build_skips,
         "setup": build_setup, "rating": build_rating,
         "discovery": build_discovery, "inicio": build_inicio, "ai": build_ai, "recap": build_recap,
         "notifications": build_notifications, "weather": build_weather, "themes": build_themes,
         "splash": build_splash, "light": build_light, "apps": build_apps,
         "pagetextures": build_pagetextures, "games": build_games, "live": build_live}[step]()


if __name__ == "__main__":
    main()
