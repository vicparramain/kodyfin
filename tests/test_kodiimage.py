"""A picture as Kodi's texture cache keys it (kodyfin.kodiimage): keyed by a version, never resized."""
from kodyfin import kodiimage


def test_a_version_makes_a_new_key():
    url = kodiimage.wrap("/storage/emulated/0/Android/media/x/banners/a.png", version=1700)
    assert url == "image://%2fstorage%2femulated%2f0%2fAndroid%2fmedia%2fx%2fbanners%2fa.png/transform?v=1700"
    assert kodiimage.wrap("C:\\k\\a.png", 3) == "image://C%3a%5ck%5ca.png/transform?v=3"


def test_what_needs_no_key_stays_as_it_is():
    # no version (androidapp://, a file that is gone), the skin's own pictures, nothing, or already wrapped
    assert kodiimage.wrap("androidapp://sources/apps/com.example.png") == "androidapp://sources/apps/com.example.png"
    assert kodiimage.wrap("apps/surface.png", 5) == "apps/surface.png"
    assert kodiimage.wrap("", 5) == ""
    wrapped = kodiimage.wrap("/sdcard/a.png", 9)
    assert kodiimage.wrap(wrapped, 10) == wrapped
