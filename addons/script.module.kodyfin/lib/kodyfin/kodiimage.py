"""A picture as Kodi's texture cache keys it, keyed by a version, so a file rewritten under the same path is
read again at once.

Kodi caches a picture under the address it was asked for: image://<the picture's address, CURL::Encode'd:
lowercase hex, letters, digits and -._!() kept>/, and with options image://<...>/transform?<options> (Kodi's
own CTextureUtils::GetWrappedImageURL), the options part of the key (Kodi 22 keeps it as
image://<...>/?<options>, IMAGE_FILES::CImageFileURL::ToCacheKey). A local file's copy is checked against the
file only once a day, so a banner the companion draws anew would show its old copy until then; a new version
is a new key.

Kodi 22 resizes nothing as it caches a picture: its CTextureCacheJob::CacheTexture keeps it whole (up to
imageres) whatever width and height the address names, which only its web server's image route reads (Kodi 21
still resized). Measured on the PC's Kodi 22 RC2 (1 December 2026): banners asked at 176x99 and 71x40 were
cached at their 352x198, a copy for each address, and each new address loaded anew (Añadir app's pictures came
two seconds late). So a picture is drawn from its file as it is, at twice the drawn size where it can be.
"""

SAFE = frozenset(b"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._!()")


def encode(url):
    """url as CURL::Encode writes it."""
    return "".join(chr(b) if b in SAFE else "%{:02x}".format(b) for b in url.encode("utf-8"))


def wrap(url, version=None):
    """url as Kodi caches it, keyed by version when given. A picture of the skin's (no scheme, no drive, not
    absolute), one already wrapped, or one with no version is left as it is."""
    if version is None or not url or url.startswith("image://"):
        return url
    if not ("://" in url or url.startswith("/") or url[1:3] in (":\\", ":/")):
        return url
    return "image://{}/transform?v={}".format(encode(url), version)
