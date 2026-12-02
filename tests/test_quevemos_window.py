"""¿Qué vemos?'s window (the plugin's resources/lib/quevemos.py) on the computer, with test_searchwindow's
stand-ins for Kodi's modules: an answer shows three by three, Jellyfin first, each card with its reason; Otras
tres shows the next three and, once they are spent, asks again without the titles shown, keeping its focus;
nothing that fits says so. Invented titles and ids."""

import importlib
import sys

from test_searchwindow import Spanish, entry, item, window  # noqa: F401 (window: the fixture)


class Picker(object):
    def __init__(self):
        self.api = type("Api", (), {"image_url": staticmethod(lambda item_id, kind, tag=None, **size: "http://s/" + item_id)})
        self.asked = []

    def pick(self, request, key, model, shown=(), shown_outside=(), round_=0):
        self.asked.append((request, set(shown), set(shown_outside), round_))
        return request


def opened(window, monkeypatch):  # noqa: F811
    from kodyfin import present
    monkeypatch.delitem(sys.modules, "resources.lib.quevemos", raising=False)
    module = importlib.import_module("resources.lib.quevemos")
    monkeypatch.setattr(module.askai, "available", lambda addon=None: ("key", ""))
    texts = present.Texts()
    texts.movie, texts.show = "Película", "Serie"
    strings = {module.ASKING: "¿Qué te apetece ver?", module.THINKING: "Eligiendo tres para ti…",
               module.THINKING_MORE: "Eligiendo otras tres…", module.NOTHING: "Nada encaja con «{request}»",
               module.NO_KEY: "Sin clave", "quoted": "«{request}»"}
    made = module.QueVemosWindow("x", "path", "default", "1080i")
    picker = Picker()
    made.start(picker, texts, Spanish(), strings)
    return module, made, picker


def answer(module, servers, outside):
    items = [dict(item("s{}".format(n), "Serie {}".format(n), 2020 + n, kind="Series"), BackdropImageTags=["b"])
             for n in range(1, servers + 1)]
    others = [entry(900000 + n, "Fuera {}".format(n), 2024) for n in range(1, outside + 1)]
    reasons = {it["Id"]: "Motivo de {}".format(it["Name"]) for it in items}
    reasons.update({"Movie:{}".format(other["tmdb"]): "Motivo de {}".format(other["title"]) for other in others})
    return module.askai.Answer("found", items, reasons, None, ["Series:k{}".format(n) for n in range(1, servers + 1)],
                               others)


def labels(made):
    return [card.label for card in made.getControl(700).items]


def test_threes_show_jellyfin_first_and_otras_tres_asks_again_once_spent(window, monkeypatch):  # noqa: F811
    module, made, picker = opened(window, monkeypatch)
    made.ask("algo ligero")
    assert made.props["kodyfin.qv.request"] == "«algo ligero»" and made.props["kodyfin.qv.busy"] == "true"
    assert picker.asked == [("algo ligero", set(), set(), 0)]
    made.answer = answer(module, 5, 2)
    made.show_answer(made.answer)
    assert labels(made) == ["Serie 1", "Serie 2", "Fuera 1"] and made.focused == module.CARDS
    first = made.getControl(700).items
    assert first[0].props["reason"] == "Motivo de Serie 1" and first[2].props["kind"] == "elsewhere"
    assert first[2].props["reason"] == "Motivo de Fuera 1" and made.props["kodyfin.qv.elsewhere"] == "true"
    assert first[0].art["picture"].startswith("http://s/") and first[2].props["source"] == "service"
    made.setFocusId(module.MORE)
    made.more()
    assert labels(made) == ["Serie 3", "Serie 4", "Fuera 2"]
    made.more()
    assert labels(made) == ["Serie 5"] and "kodyfin.qv.elsewhere" not in made.props
    made.more()  # spent: the same request again, without every title shown
    assert picker.asked[-1] == ("algo ligero", {"Series:k1", "Series:k2", "Series:k3", "Series:k4", "Series:k5"},
                                {"Movie:900001", "Movie:900002"}, 1)
    assert made.props["kodyfin.qv.more"] == "true" and made.focused == module.MORE  # Otras tres keeps the focus
    assert made.props["kodyfin.qv.message"] == "Eligiendo otras tres…" and "kodyfin.qv.cards" not in made.props
    made.answer = answer(module, 3, 0)
    made.show_answer(made.answer)
    assert labels(made) == ["Serie 1", "Serie 2", "Serie 3"] and made.focused == module.MORE
    assert "kodyfin.qv.more" not in made.props


def test_nothing_that_fits_says_so_and_a_three_is_never_theirs_alone(window, monkeypatch):  # noqa: F811
    module, made, _ = opened(window, monkeypatch)
    made.ask("algo imposible")
    made.answer = answer(module, 0, 2)
    made.show_answer(made.answer)
    assert made.props["kodyfin.qv.message"] == "Nada encaja con «algo imposible»"
    assert "kodyfin.qv.cards" not in made.props and labels(made) == []
