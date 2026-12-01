"""A picture as Kodi's texture cache keys it (kodyfin.kodiimage): resized once, or keyed by a version."""
from kodyfin import kodiimage


def test_a_picture_is_wrapped_as_kodi_keys_it_with_its_resize():
    url = kodiimage.wrap("https://image.tmdb.org/t/p/w92/n.png", 64, 64)
    assert url == ("image://https%3a%2f%2fimage.tmdb.org%2ft%2fp%2fw92%2fn.png/"
                   "transform?width=64&height=64&scaling_algorithm=lanczos")


def test_a_version_makes_a_new_key_and_the_skins_own_pictures_stay_as_they_are():
    url = kodiimage.wrap("/storage/emulated/0/Android/media/x/banners/a.png", version=1700)
    assert url.startswith("image://%2fstorage%2femulated%2f0%2fAndroid%2fmedia%2fx%2fbanners%2fa.png/")
    assert url.endswith("/transform?v=1700")
    assert kodiimage.wrap("apps/surface.png") == "apps/surface.png"
    assert kodiimage.wrap("") == ""
    wrapped = kodiimage.wrap("C:\k\a.png", 176, 99, version=3)
    assert wrapped.endswith("transform?width=176&height=99&scaling_algorithm=lanczos&v=3")
    assert kodiimage.wrap(wrapped) == wrapped
