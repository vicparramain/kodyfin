"""A local test video for the player: chapters, two audio tracks and three subtitle tracks.

Usage: python tools/test_video.py [--pc] [--minutes N] [--foreign] [--name file.mkv]

Writes build/test-video/kodyfin-test.mkv (Matroska, written here byte by byte: no ffmpeg
needed). With --pc it also copies it into the desktop Kodi's profile folder, which the
Microsoft Store build can read, so it plays as special://profile/kodyfin-test.mkv:

  python tools/dev.py --pc rpc Player.Open '{"item": {"file": "special://profile/kodyfin-test.mkv"}}'

Nothing of it touches the server: playing anything from the friend's server would change the
user's watch history, so the player is tested with this file.

- Video: MJPEG at 4 frames a second, 960x540, a dusk gradient with the time and the chapter
  in large type, so a capture shows where playback is.
- Audio: Spanish 5.1 (default) and English 2.0, silent PCM.
- Subtitles: Spanish full (default), Spanish forced (flagged), English full; a line every few
  seconds, some of them two lines long.
- Chapters: six, at uneven times, named as files often name them.
- --foreign: a title without Spanish subtitles, for the AI subtitles: English audio first (the
  default), then Castellano; subtitles English and the forced Spanish only.
- --name: the file's name, such as one holding the item id a test stands in (JellyCon's now_playing
  counts only for a file whose path holds its item_id).
"""

import io
import os
import struct
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

REPO = Path(__file__).resolve().parent.parent
OUT = REPO / "build" / "test-video" / "kodyfin-test.mkv"
FONT = REPO / "addons" / "skin.kodyfin.tv" / "fonts" / "Inter-SemiBold.ttf"
MONO = REPO / "addons" / "skin.kodyfin.tv" / "fonts" / "JetBrainsMono-Medium.ttf"

WIDTH, HEIGHT, FPS = 960, 540, 4
RATE = 8000  # Hz: silence needs no more, and keeps the file small

CHAPTERS = [(0, "Intro"), (45, "Capítulo 2"), (90, "La niebla"), (160, "El faro"), (215, "La radio"), (260, "Créditos")]
LINES = {
    "spa": ["—¿Has oído eso? Viene del faro.", "—No es el faro.\n—Es la radio de mi padre.",
            "Cada noche, a la misma hora.", "—¿Quién está ahí?", "La niebla no se va a ir mañana.",
            "—Tienes que volver al pueblo.\n—No pienso irme sin saberlo."],
    "eng": ["—Did you hear that? It's coming from the lighthouse.", "—It's not the lighthouse.\n—It's my father's radio.",
            "Every night, at the same time.", "—Who's there?", "The fog won't lift tomorrow.",
            "—You have to go back to the village.\n—Not until I know."],
}
FORCED = ["[Cartel: FARO DE ORILLA NORTE]", "[Radio: «Aquí Orilla Norte, cambio»]"]


# ----- EBML --------------------------------------------------------------------------

def vint(value, length=None):
    """An EBML variable-size integer (element sizes, track numbers in blocks)."""
    if length is None:
        length = 1
        while value >= (1 << (7 * length)) - 1:
            length += 1
    return ((1 << (7 * length)) | value).to_bytes(length, "big")


def element(element_id, payload):
    head = element_id.to_bytes((element_id.bit_length() + 7) // 8, "big")
    return head + vint(len(payload)) + payload


def uint(element_id, value, size=None):
    size = size or max(1, (value.bit_length() + 7) // 8)
    return element(element_id, value.to_bytes(size, "big"))


def double(element_id, value):
    return element(element_id, struct.pack(">d", value))


def text(element_id, value):
    return element(element_id, value.encode("utf-8"))


def master(element_id, *children):
    return element(element_id, b"".join(children))


# ----- content -------------------------------------------------------------------------

def background():
    """The dusk gradient of the mockups' player boards."""
    stops = [(0.0, (22, 36, 63)), (0.27, (59, 58, 99)), (0.45, (140, 91, 116)), (0.565, (229, 154, 99)),
             (0.595, (246, 192, 127)), (0.6, (31, 61, 71)), (0.72, (20, 44, 51)), (1.0, (11, 23, 27))]
    image = Image.new("RGB", (WIDTH, HEIGHT))
    draw = ImageDraw.Draw(image)
    for y in range(HEIGHT):
        t = y / (HEIGHT - 1)
        for (p0, c0), (p1, c1) in zip(stops, stops[1:]):
            if p0 <= t <= p1:
                k = (t - p0) / (p1 - p0) if p1 > p0 else 0
                draw.line([(0, y), (WIDTH, y)], fill=tuple(round(a + (b - a) * k) for a, b in zip(c0, c1)))
                break
    return image


def chapter_at(second):
    return max((start, name) for start, name in CHAPTERS if start <= second)


def frame(base, second):
    image = base.copy()
    draw = ImageDraw.Draw(image)
    big = ImageFont.truetype(str(MONO), 96)
    small = ImageFont.truetype(str(FONT), 30)
    clock = "{}:{:02d}".format(second // 60, second % 60)
    draw.text((WIDTH // 2, 180), clock, font=big, fill=(244, 245, 247), anchor="mm")
    number = CHAPTERS.index(chapter_at(second)) + 1
    draw.text((WIDTH // 2, 260), "{} · {}".format(number, chapter_at(second)[1]), font=small,
              fill=(230, 232, 236), anchor="mm")
    out = io.BytesIO()
    image.save(out, "JPEG", quality=70)
    return out.getvalue()


def cues(duration):
    """[(start ms, end ms, text)] per subtitle track: a line every 7 s, the forced ones rarer."""
    tracks = {"spa": [], "eng": [], "forced": []}
    for n, start in enumerate(range(3, duration - 5, 7)):
        for language in ("spa", "eng"):
            lines = LINES[language]
            tracks[language].append((start * 1000, (start + 4) * 1000, lines[n % len(lines)]))
        if n % 4 == 1:
            tracks["forced"].append((start * 1000, (start + 3) * 1000, FORCED[(n // 4) % len(FORCED)]))
    return tracks


# ----- the file --------------------------------------------------------------------------

def build(minutes, foreign=False):
    duration = int(minutes * 60)
    base = background()
    subtitles = cues(duration)
    audio_tracks = [(2, "spa", "Castellano AC3 5.1", 6, True), (3, "eng", "English", 2, False)]
    subtitle_tracks = [(4, "spa", "Español", subtitles["spa"], True, False),
                       (5, "spa", "Español (Forzados)", subtitles["forced"], False, True),
                       (6, "eng", "English", subtitles["eng"], False, False)]
    if foreign:
        audio_tracks = [(2, "eng", "English", 2, True), (3, "spa", "Castellano AC3 5.1", 6, False)]
        subtitle_tracks = [(4, "eng", "English", subtitles["eng"], False, False),
                           (5, "spa", "Español (Forzados)", subtitles["forced"], False, True)]

    header = master(0x1A45DFA3, uint(0x4286, 1), uint(0x42F7, 1), uint(0x42F2, 4), uint(0x42F3, 8),
                    text(0x4282, "matroska"), uint(0x4287, 4), uint(0x4285, 2))
    info = master(0x1549A966, uint(0x2AD7B1, 1000000), double(0x4489, duration * 1000.0),
                  text(0x4D80, "kodyfin test_video.py"), text(0x5741, "kodyfin test_video.py"),
                  text(0x7BA9, "kodyfin test video"))
    entries = [master(0xAE, uint(0xD7, 1), uint(0x73C5, 1), uint(0x83, 1), text(0x86, "V_MJPEG"),
                      uint(0x23E383, 1000000000 // FPS), text(0x22B59C, "und"),
                      master(0xE0, uint(0xB0, WIDTH), uint(0xBA, HEIGHT)))]
    for number, language, name, channels, default in audio_tracks:
        entries.append(master(0xAE, uint(0xD7, number), uint(0x73C5, number), uint(0x83, 2),
                              text(0x86, "A_PCM/INT/LIT"), text(0x22B59C, language), text(0x536E, name),
                              uint(0x88, 1 if default else 0),
                              master(0xE1, double(0xB5, float(RATE)), uint(0x9F, channels), uint(0x6264, 16))))
    for number, language, name, _, default, forced in subtitle_tracks:
        entries.append(master(0xAE, uint(0xD7, number), uint(0x73C5, number), uint(0x83, 0x11),
                              text(0x86, "S_TEXT/UTF8"), text(0x22B59C, language), text(0x536E, name),
                              uint(0x88, 1 if default else 0), uint(0x55AA, 1 if forced else 0), uint(0x9C, 0)))
    tracks = master(0x1654AE6B, *entries)
    atoms = []
    for k, (start, name) in enumerate(CHAPTERS):
        end = CHAPTERS[k + 1][0] if k + 1 < len(CHAPTERS) else duration
        atoms.append(master(0xB6, uint(0x73C4, k + 1), uint(0x91, start * 1000000000), uint(0x92, end * 1000000000),
                            master(0x80, text(0x85, name), text(0x437C, "spa"))))
    chapters = master(0x1043A770, master(0x45B9, uint(0x45BC, 1), uint(0x45DB, 1), *atoms))

    # One cluster a second: the frames of that second, its audio, and the subtitles starting in it
    frames = {}
    clusters = []
    for second in range(duration):
        if second not in frames:
            frames[second] = frame(base, second)
        blocks = []
        for k in range(FPS):
            # Each frame with its share of every audio track: small audio packets keep Kodi's
            # audio engine fed evenly (one second at once made it stall and drift)
            relative = k * 1000 // FPS
            blocks.append(element(0xA3, vint(1) + struct.pack(">hB", relative, 0x80) + frames[second]))
            for number, _, _, channels, _ in audio_tracks:
                silence = bytes(RATE // FPS * channels * 2)
                blocks.append(element(0xA3, vint(number) + struct.pack(">hB", relative, 0x80) + silence))
        for number, _, _, lines, _, _ in subtitle_tracks:
            for start, end, line in lines:
                if second * 1000 <= start < (second + 1) * 1000:
                    block = element(0xA1, vint(number) + struct.pack(">hB", start - second * 1000, 0)
                                    + line.encode("utf-8"))
                    blocks.append(master(0xA0, block, uint(0x9B, end - start)))
        clusters.append(master(0x1F43B675, uint(0xE7, second * 1000), *blocks))
        frames.pop(second - 1, None)

    # Cues before the clusters, with fixed-size positions so their own size is known first
    def cue_bytes(positions):
        return master(0x1C53BB6B, *[master(0xBB, uint(0xB3, second * 1000, 4),
                                           master(0xB7, uint(0xF7, 1), uint(0xF1, position, 8)))
                                    for second, position in enumerate(positions)])

    before = len(info) + len(tracks) + len(chapters)
    cue_size = len(cue_bytes([0] * len(clusters)))
    positions, offset = [], before + cue_size
    for cluster in clusters:
        positions.append(offset)
        offset += len(cluster)
    body = info + tracks + chapters + cue_bytes(positions) + b"".join(clusters)
    return header + element(0x18538067, body)


def main():
    args = sys.argv[1:]
    minutes = float(args[args.index("--minutes") + 1]) if "--minutes" in args else 5
    out = OUT.with_name(args[args.index("--name") + 1]) if "--name" in args else OUT
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(build(minutes, foreign="--foreign" in args))
    print("{} ({:.1f} MB)".format(out, out.stat().st_size / 1e6))
    if "--pc" in args:
        local = Path(os.environ.get("LOCALAPPDATA", ""))
        packages = sorted(local.glob("Packages/XBMCFoundation.Kodi_*"))
        if not packages:
            sys.exit("No Kodi from the Microsoft Store found on this computer")
        target = packages[0] / "LocalCache" / "Roaming" / "Kodi" / "userdata" / out.name
        target.write_bytes(out.read_bytes())
        print("copied for the desktop Kodi: special://profile/" + out.name)


if __name__ == "__main__":
    main()
