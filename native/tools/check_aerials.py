"""Check Apple's aerials list, which Salvapantallas' Vistas aéreas reads on the TV (dream/AppleAerials.kt).

Usage: python -I native/tools/check_aerials.py [--files]

The household's choice of 12 December 2026 (CLAUDE.md): Vistas aéreas streams Apple TV's own aerial videos from
Apple's server, as Apple TV shows them. The TV reads Apple's list itself, so nothing of it is kept in the repo; this
checks that the list still answers in the shape the TV reads:
- the root certificate the TV trusts for Apple's server alone (res/raw/apple_root_ca.der, named in
  res/xml/network_security_config.xml) is Apple Root CA, by its SHA-256;
- the list (one GET, TLS checked against that root alone) holds entries.json with each video's id, category, points
  of interest and 4K SDR and 1080p H.264 addresses, on Apple's server, and the Spanish and English names of the
  categories and points of interest (binary plists).

With --files, a HEAD of each video's two addresses: their status and size. Counts only: no Apple text is printed.
"""

import hashlib
import io
import json
import pathlib
import plistlib
import ssl
import sys
import tarfile
import urllib.error
import urllib.request

LIST = "https://sylvan.apple.com/Aerials/resources-16.tar"
HOST = "sylvan.apple.com"
ROOT = pathlib.Path(__file__).resolve().parents[1] / "app/src/main/res/raw/apple_root_ca.der"
# Apple Root CA (https://www.apple.com/appleca/AppleIncRootCertificate.cer), valid until 9 February 2035
ROOT_SHA256 = "b0b1730ecbc7ff4505142c49f1295e6eda6bcaed7e2c68c5be91b5a11001f024"
AGENT = "Mozilla/5.0 (vesper-tools)"
CATEGORIES = {"AerialCategorySpace", "AerialCategoryLandscapes", "AerialCategoryCities", "AerialCategoryUnderwater"}
LANGUAGES = ("es", "en")


def context():
    der = ROOT.read_bytes()
    if hashlib.sha256(der).hexdigest() != ROOT_SHA256:
        sys.exit("%s is not Apple Root CA" % ROOT.name)
    made = ssl.create_default_context(cadata=ssl.DER_cert_to_PEM_cert(der))
    return made


def fetch(url, tls, method="GET"):
    request = urllib.request.Request(url, method=method, headers={"User-Agent": AGENT})
    with urllib.request.urlopen(request, timeout=60, context=tls) as response:
        return response.status, response.headers, (response.read() if method == "GET" else b"")


def read(tar_bytes):
    """The list's videos and the names in Spanish and English: what the TV reads, and what is wrong with it."""
    archive = tarfile.open(fileobj=io.BytesIO(tar_bytes))
    entries = json.load(archive.extractfile("entries.json"))
    names = {}
    for language in LANGUAGES:
        member = "TVIdleScreenStrings.bundle/%s.lproj/Localizable.nocache.strings" % language
        names[language] = plistlib.loads(archive.extractfile(member).read())
    wrong = []
    categories = {}
    for category in entries.get("categories", []):
        key = category.get("localizedNameKey")
        if key not in CATEGORIES:
            wrong.append("a category unknown: %s" % key)
        categories[category.get("id")] = key
        for language in LANGUAGES:
            if not names[language].get(key):
                wrong.append("category %s has no %s name" % (key, language))
    videos = entries.get("assets", [])
    for video in videos:
        label = video.get("id", "?")
        for field in ("id", "url-4K-SDR", "url-1080-H264"):
            if not video.get(field):
                wrong.append("%s has no %s" % (label, field))
        for field in ("url-4K-SDR", "url-1080-H264"):
            if video.get(field) and not video[field].startswith("https://%s/" % HOST):
                wrong.append("%s's %s is not on %s" % (label, field, HOST))
        if len(video.get("categories", [])) != 1 or video["categories"][0] not in categories:
            wrong.append("%s has no category of the list" % label)
        points = video.get("pointsOfInterest") or {}
        if not points:
            wrong.append("%s has no point of interest" % label)
        for at, key in points.items():
            if not at.isdigit():
                wrong.append("%s has a point of interest at %r" % (label, at))
            for language in LANGUAGES:
                if not names[language].get(key):
                    wrong.append("%s's point at %s s has no %s name" % (label, at, language))
    return categories, videos, wrong


def main():
    files = "--files" in sys.argv
    tls = context()
    status, headers, body = fetch(LIST, tls)
    print("list: %s, %d KB" % (status, len(body) // 1024))
    categories, videos, wrong = read(body)
    by_category = {}
    for video in videos:
        key = categories.get((video.get("categories") or [None])[0])
        by_category[key] = by_category.get(key, 0) + 1
    print("%d videos: %s" % (len(videos), ", ".join("%s %d" % (k, n) for k, n in sorted(by_category.items(), key=str))))
    print("points of interest: %d" % sum(len(v.get("pointsOfInterest") or {}) for v in videos))
    bad = 0
    if files:
        total = 0
        for video in videos:
            for field in ("url-4K-SDR", "url-1080-H264"):
                try:
                    answer, headers, _ = fetch(video[field], tls, method="HEAD")
                    size = int(headers.get("Content-Length") or -1)
                except (urllib.error.URLError, OSError) as error:
                    answer, size = type(error).__name__, -1
                if answer != 200 or size <= 0:
                    bad += 1
                    print("  %s %s: %s" % (video.get("id"), field, answer))
                elif field == "url-4K-SDR":
                    total += size
        print("4K SDR files: %.1f GB in all; %d addresses failed" % (total / 1e9, bad))
    for line in wrong:
        print("WRONG", line)
    sys.exit(1 if wrong or bad else 0)


if __name__ == "__main__":
    main()
