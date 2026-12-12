"""Checks the screensaver's clips and sounds (native/app/src/main/assets/dream/clips.json) where they are published.

    python native/tools/dream_clips.py            # each file's address answers, with the size the manifest says
    python native/tools/dream_clips.py --pages    # and each source page answers (Pexels' pages need a browser: skipped)

Only HEAD requests: nothing is downloaded, the TV downloads the files itself (dream/DreamKeeper.kt), all but any
marked stream, which it plays from their addresses. Vistas aéreas are not here: the TV reads Apple's list itself
(native/tools/check_aerials.py checks it). Exits 1 when an address fails or a size differs, so the manifest is put
right before the TV meets it."""

import json
import os
import sys
import urllib.error
import urllib.request

MANIFEST = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets", "dream", "clips.json")
AGENT = "Mozilla/5.0 (vesper-tools)"


def head(url):
    request = urllib.request.Request(url, method="HEAD", headers={"User-Agent": AGENT})
    try:
        with urllib.request.urlopen(request, timeout=40) as response:
            return response.status, int(response.headers.get("Content-Length") or -1)
    except urllib.error.HTTPError as error:
        return error.code, -1
    except Exception as error:  # a timeout, a refused connection
        return type(error).__name__, -1


def main():
    pages = "--pages" in sys.argv
    with open(MANIFEST, encoding="utf-8") as f:
        clips = json.load(f)["clips"]
    bad = 0
    total = 0
    for clip in clips:
        status, size = head(clip["url"])
        ok = status == 200 and size == clip["bytes"]
        if not clip.get("stream"):
            total += clip["bytes"]
        line = "%-20s %-6s %s" % (clip["id"], "ok" if ok else "WRONG", "%.1f MB" % (clip["bytes"] / 1e6))
        if not ok:
            bad += 1
            line += "  (answered %s, %s bytes)" % (status, size)
        if pages and "pexels.com" not in clip["page"]:
            page_status, _ = head(clip["page"])
            line += "  page %s" % page_status
        print(line)
    streams = sum(1 for clip in clips if clip.get("stream"))
    print("%d files to download, %.0f MB in all; %d played from their addresses; %d wrong"
          % (len(clips) - streams, total / 1e6, streams, bad))
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
