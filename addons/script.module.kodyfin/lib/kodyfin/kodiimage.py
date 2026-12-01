"""A picture as Kodi's texture cache keys it, with the options that make the cache resize it once.

Kodi caches a picture under the address it was asked for (CTextureUtils::GetWrappedImageURL):
image://<the picture's address, CURL::Encode'd: lowercase hex, letters, digits and -._!() kept>/, and with
options image://<...>/transform?<options>. Its texture cache job (CTextureCacheJob::DecodeImageURL) reads
width, height and scaling_algorithm from them and keeps the picture resized so, once, with swscale's filter
(lanczos here): drawn at its size, or at half of it, the GUI's bilinear sampling (no mipmaps) only ever halves
it. Any other option (a version) only makes a new key, so a picture rewritten under the same path is read
again at once, not after Kodi's daily check of a local file.
"""

SAFE = frozenset(b"abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._!()")
SCALING = "lanczos"


def encode(url):
    """url as CURL::Encode writes it."""
    return "".join(chr(b) if b in SAFE else "%{:02x}".format(b) for b in url.encode("utf-8"))


def wrap(url, width=0, height=0, version=None):
    """url as Kodi caches it: resized to fit width x height (keeping its shape) when given, and keyed by
    version when given. A picture of the skin's (no scheme, no drive, not absolute) is left as it is."""
    if not url or url.startswith("image://") or not ("://" in url or url.startswith("/") or url[1:3] in (":\\", ":/")):
        return url
    options = []
    if width and height:
        options += ["width={}".format(int(width)), "height={}".format(int(height)), "scaling_algorithm=" + SCALING]
    if version is not None:
        options.append("v={}".format(version))
    return "image://" + encode(url) + "/" + ("transform?" + "&".join(options) if options else "")
