"""Ponme al día and ¿Qué me he perdido?, service.kodyfin's side (resources/lib/recaps.py), run with
stand-ins for Kodi and the server, its threads run at once: the pill and the dialogue fetched while
the invented episode plays, a press of the pill, the recap kept or made, the offer after a week, and
the recaps made ahead. Gemini is never asked: kodyfin.recap's requests are stood in for."""

import copy
import datetime
import importlib.util
import json
import sys
import threading
import types
from pathlib import Path

import kodicalls
import pytest

from kodyfin import ai, recap
from kodyfin import subtitletext as st

ROOT = Path(__file__).resolve().parent.parent
SERVICE = ROOT / "addons" / "service.kodyfin" / "resources" / "lib" / "recaps.py"
NOW = datetime.datetime(2026, 11, 30, 21, 0)
STRINGS = {32410: "Hasta {ref}, minuto {minute}", 32411: "Hasta el final de {ref}", 32412: "Hasta el minuto {minute}",
           32413: "T{season} · E{episode}", 32414: "Los últimos {minutes} minutos", 32415: "Desde el principio",
           32416: "La dejaste hace {count} días", 32417: "La dejaste hace {count} semanas",
           32418: "La dejaste hace {count} meses", 32420: "Repasando los últimos minutos…",
           32424: "Sin subtítulos no hay de dónde sacarlo.", 32425: "Se ha agotado la cuota de Gemini de hoy.",
           32428: "Añade una clave de Gemini en Ajustes › Cuentas."}


def srt(cues):
    def clock(seconds):
        whole = int(seconds)
        return "{:02d}:{:02d}:{:02d},{:03d}".format(whole // 3600, whole // 60 % 60, whole % 60,
                                                    int(round((seconds - whole) * 1000)))
    return "\n".join("{}\n{} --> {}\n{}\n".format(n + 1, clock(cue.start), clock(cue.end), cue.text)
                     for n, cue in enumerate(cues)).encode("utf-8")


class Server(object):
    """The invented series on a stand-in Jellyfin: the episode in progress has a Spanish text track."""

    def __init__(self, sample):
        self.sample = sample
        self.asked = []

    def item(self, item_id):
        self.asked.append(("item", item_id))
        if item_id == "series-orilla":
            return {"Id": "series-orilla", "Type": "Series", "Name": "Orilla Norte", "ImageTags": {}}
        episode = copy.deepcopy(next(e for e in self.sample["episodes"] if e["Id"] == item_id))
        episode.update(SeriesName="Orilla Norte", MediaSources=[{"Id": item_id, "MediaStreams": [
            {"Type": "Subtitle", "Index": 3, "Language": "spa", "Codec": "subrip", "IsTextSubtitleStream": True}]}])
        return episode

    def story(self, series_id):
        self.asked.append(("story", series_id))
        return copy.deepcopy(self.sample["episodes"])

    def subtitle(self, item_id, source_id, index, fmt="srt", timeout=None):
        self.asked.append(("subtitle", item_id))
        # Enough cues for a 52-minute episode (recap.enough): its own, and lines later on
        later = [st.Cue(2400.0 + 10 * n, 2402.0 + 10 * n, "Más tarde, línea {}.".format(n)) for n in range(50)]
        return srt(self.sample["cues"] + later)

    def resume(self, limit=20):
        return [self.item("ep206")]

    def next_up(self, limit=20):
        return []


class Kodi(object):
    def __init__(self):
        self.home = {}
        self.conditions = {}
        self.logged = []
        self.position = 0.0
        self.playing = True


@pytest.fixture
def kodi(monkeypatch, tmp_path, fixture):
    fake = Kodi()
    sample = fixture("recap_invented")
    sample["cues"] = [st.Cue(*cue) for cue in sample["cues"]]
    fake.sample = sample
    fake.server = Server(sample)
    fake.key = "the-key"

    xbmc = types.ModuleType("xbmc")
    xbmc.LOGINFO, xbmc.LOGWARNING, xbmc.LOGERROR = 1, 2, 3
    xbmc.ISO_639_1, xbmc.ISO_639_2 = 0, 1
    xbmc.log = lambda message, level=1: fake.logged.append(message)
    xbmc.getLanguage = lambda form=0: "es" if form == 0 else "spa"
    # Window(Home) and the conditions as the service reads them, with no GUI lock (resources/lib/nolock.py)
    kodicalls.install(xbmc, fake.home, fake.conditions)

    class Player(object):
        def getTime(self):
            return fake.position

        def isPlayingVideo(self):
            return fake.playing
    xbmc.Player = Player
    xbmcgui = types.ModuleType("xbmcgui")
    xbmcaddon = types.ModuleType("xbmcaddon")

    class Addon(object):
        def getLocalizedString(self, string_id):
            return STRINGS.get(string_id, "#{}".format(string_id))
    xbmcaddon.Addon = Addon
    xbmcvfs = types.ModuleType("xbmcvfs")
    xbmcvfs.translatePath = lambda path: str(tmp_path / Path(path.rstrip("/")).name)
    resources = types.ModuleType("resources")
    lib = types.ModuleType("resources.lib")
    aipass = types.ModuleType("resources.lib.aipass")
    aipass.settings = lambda: (fake.key, "", True)
    for name, module in (("xbmc", xbmc), ("xbmcgui", xbmcgui), ("xbmcaddon", xbmcaddon), ("xbmcvfs", xbmcvfs),
                         ("resources", resources), ("resources.lib", lib), ("resources.lib.aipass", aipass)):
        monkeypatch.setitem(sys.modules, name, module)
    kodicalls.load_nolock(monkeypatch, "service.kodyfin", lib)
    spec = importlib.util.spec_from_file_location("recaps_under_test", SERVICE)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)

    class AtOnce(object):
        """A thread that runs as it starts: the tests see what it published right away."""

        def __init__(self, target=None, args=(), name=None, daemon=None):
            self.target, self.args = target, args

        def start(self):
            self.target(*self.args)

    class Never(object):
        def __init__(self, *args, **kwargs):
            pass

        def start(self):
            pass

        def cancel(self):
            pass
    module.threading = types.SimpleNamespace(Thread=AtOnce, Timer=Never, Event=threading.Event, Lock=threading.Lock)
    module.utcnow = lambda: NOW
    fake.module = module
    fake.player = Player()
    fake.recaps = module.Recaps(lambda: fake.server)
    fake.asked = []

    def told(client, data):
        assert ai.TURN.locked()  # the service's turn, shared with the translation of subtitles
        fake.asked.append(data)
        answer = ai.Answer({}, {"prompt": 600, "output": 100}, 0.9, 1, "gemini-3.5-flash-lite")
        return ["Prueban la llave.", "Justo ahora, la voz dice el nombre de Tomás."], 0, answer
    monkeypatch.setattr(recap, "missed", told)
    monkeypatch.setattr(recap, "recap", told)
    return fake


def play(kodi, item_id="ep206", at=2120.0, resuming=""):
    kodi.home["plugin.video.jellycon-currently_playing_id"] = item_id
    if resuming:
        kodi.home["kodyfin.resuming"] = resuming
    kodi.position = at
    kodi.recaps.tick(kodi.player)


def test_a_file_with_text_subtitles_gets_the_pill_and_its_dialogue_45_s_in(kodi):
    play(kodi)
    assert kodi.home["kodyfin.missed.on"] == "1"
    assert ("subtitle", "ep206") not in kodi.server.asked
    kodi.position += 50
    kodi.recaps.tick(kodi.player)
    assert ("subtitle", "ep206") in kodi.server.asked
    assert kodi.recaps.playing.ready.is_set()
    assert any("recaps: dialogue fetched" in line for line in kodi.logged)


def test_without_a_key_no_pill_and_nothing_fetched(kodi):
    kodi.key = ""
    play(kodi)
    kodi.position += 50
    kodi.recaps.tick(kodi.player)
    assert "kodyfin.missed.on" not in kodi.home
    assert ("subtitle", "ep206") not in kodi.server.asked


def test_what_was_missed_is_told_from_the_kept_dialogue(kodi):
    play(kodi)
    kodi.position += 50
    kodi.recaps.tick(kodi.player)
    kodi.recaps.on_notification("service.kodyfin", "Other.missed", "")
    assert kodi.home["kodyfin.missed.state"] == "ready"
    assert kodi.home["kodyfin.missed.text"] == "Prueban la llave.[CR][CR]Justo ahora, la voz dice el nombre de Tomás."
    assert kodi.home["kodyfin.missed.span"] == "Los últimos 10 minutos"
    assert kodi.home["kodyfin.missed.lines"] == "3"
    data = kodi.asked[-1]
    assert data["to"] == 2170  # where the video is now: seen up to 36:10, the confession included
    assert "¿Qué cartas?" in data["text"] and "Las que recibía" not in data["text"]  # 36:25, not yet
    kodi.recaps.on_notification("service.kodyfin", "Other.missed", "")  # pressed again at once: no request
    assert len(kodi.asked) == 1


def test_a_press_before_the_fetch_fetches_and_one_without_a_key_says_so(kodi):
    play(kodi)
    kodi.recaps.on_notification("service.kodyfin", "Other.missed", "")
    assert ("subtitle", "ep206") in kodi.server.asked and kodi.home["kodyfin.missed.state"] == "ready"
    kodi.key = ""
    kodi.recaps.on_notification("service.kodyfin", "Other.missed", "")
    assert kodi.home["kodyfin.missed.state"] == "message"
    assert kodi.home["kodyfin.missed.message"].startswith("Añade una clave de Gemini")


def test_gemini_out_of_quota_is_said_in_the_panel(kodi, monkeypatch):
    def spent(client, data):
        raise ai.AiError(ai.QUOTA, "429", daily=True)
    monkeypatch.setattr(recap, "missed", spent)
    play(kodi)
    kodi.recaps.on_notification("service.kodyfin", "Other.missed", "")
    assert kodi.home["kodyfin.missed.message"] == "Se ha agotado la cuota de Gemini de hoy."


def ask_recap(kodi, title="series-orilla"):
    kodi.home.update({"kodyfin.recap.want": title, "kodyfin.recap.state": "loading"})
    kodi.playing = False
    kodi.recaps.on_notification("service.kodyfin", "Other.recap", "")


def test_ponme_al_dia_is_made_kept_and_shown_then_shown_at_once(kodi):
    ask_recap(kodi)
    assert kodi.home["kodyfin.recap.state"] == "ready"
    assert kodi.home["kodyfin.recap.point"] == "Hasta T2 · E6, minuto 35"
    assert kodi.home["kodyfin.recap.title"] == "Orilla Norte" and kodi.home["kodyfin.recap.for"] == "series-orilla"
    data = kodi.asked[-1]
    assert data["last"]["ref"] == "T2 · E6" and "confiesa" not in json.dumps(data, ensure_ascii=False)
    kept = recap.Recaps(str(Path(kodi.module.xbmcvfs.translatePath("x/recaps"))))
    assert kept.get("series-orilla", "ep206@2120")["text"] is True
    ask_recap(kodi)  # asked again: the kept one, no request
    assert len(kodi.asked) == 1 and kodi.home["kodyfin.recap.state"] == "ready"


def test_an_episode_seen_whole_is_told_by_its_summary_without_an_extraction(kodi):
    for episode in kodi.sample["episodes"]:
        if episode["Id"] == "ep206":
            episode["UserData"] = {"Played": True, "PlaybackPositionTicks": 0, "LastPlayedDate": "2026-11-12T22:41:07Z"}
    ask_recap(kodi)
    assert kodi.home["kodyfin.recap.point"] == "Hasta el final de T2 · E6"
    assert ("subtitle", "ep206") not in kodi.server.asked
    assert kodi.asked[-1]["summary"].startswith("Tomás confiesa")  # seen whole: its summary may go


def test_the_point_says_what_the_server_numbered(kodi):
    label = kodi.recaps.point_label
    assert label({"kind": "series", "ref_season": None, "ref_episode": 6, "until": 35}) == "Hasta E6, minuto 35"
    assert label({"kind": "series", "ref_season": None, "ref_episode": None, "until": 35}) == "Hasta el minuto 35"
    assert label({"kind": "series", "ref_season": None, "ref_episode": None, "until": None}) == ""
    assert recap._ref({"ParentIndexNumber": 2, "IndexNumber": 6}) == "T2 · E6"
    assert recap._ref({"ParentIndexNumber": None, "IndexNumber": None}) == ""


def test_nothing_seen_says_so(kodi):
    for episode in kodi.sample["episodes"]:
        episode["UserData"] = {"Played": False, "PlaybackPositionTicks": 0}
    ask_recap(kodi)
    assert kodi.home["kodyfin.recap.state"] == "message" and not kodi.asked


def test_the_offer_comes_after_a_week_once_nothing_else_shows(kodi):
    ask_recap(kodi)  # made, as the service's preparation would have
    kodi.playing = True
    play(kodi, at=2120.0, resuming="2120")  # resumed where it was left, 18 days after
    assert kodi.recaps.playing.offer and "kodyfin.offer.from" not in kodi.home  # the resume's cover is on
    kodi.home.pop("kodyfin.resuming")
    kodi.recaps.tick(kodi.player)
    assert "kodyfin.offer.from" not in kodi.home  # Saltar intro or the OSD over the video: it waits
    kodi.conditions[kodi.module.FREE] = True
    kodi.position = 2124.6
    kodi.recaps.tick(kodi.player)
    assert (kodi.home["kodyfin.offer.from"], kodi.home["kodyfin.offer.until"]) == ("2124", "2134")
    assert kodi.home["kodyfin.offer.note"] == "La dejaste hace 2 semanas"
    assert kodi.home["kodyfin.recap.state"] == "ready" and kodi.home["kodyfin.recap.want"] == "series-orilla"
    before = len(kodi.asked)
    kodi.recaps.on_notification("service.kodyfin", "Other.recap", "")  # the dialog's onload: shown already
    assert len(kodi.asked) == before
    kodi.playing = False
    kodi.recaps.tick(kodi.player)  # playback stops: the offer and the pill go
    assert "kodyfin.offer.from" not in kodi.home and "kodyfin.missed.on" not in kodi.home


def test_no_offer_from_the_start_nor_within_the_week(kodi):
    ask_recap(kodi)
    kodi.playing = True
    play(kodi, at=5.0)  # the episode again from its start: not where it was left
    assert not kodi.recaps.playing.offer
    kodi.module.utcnow = lambda: datetime.datetime(2026, 11, 15, 21, 0)  # three days after
    kodi.recaps.clear()
    play(kodi, at=2120.0, resuming="2120")
    assert not kodi.recaps.playing.offer


def test_seguir_viendo_is_prepared_ahead_and_paced(kodi):
    kodi.playing = False
    kodi.recaps.prepare(lambda: True, lambda: False)
    kept = recap.Recaps(str(Path(kodi.module.xbmcvfs.translatePath("x/recaps"))))
    assert kept.get("series-orilla", "ep206@2120") and len(kodi.asked) == 1
    pace = recap.Pace(str(Path(kodi.module.xbmcvfs.translatePath("x/recaps")))).read()
    assert (pace["requests"], pace["extractions"]) == (1, 1)
    kodi.recaps.prepare(lambda: True, lambda: False)  # kept: nothing more
    assert len(kodi.asked) == 1
    kodi.key = ""
    kodi.recaps.prepare(lambda: True, lambda: False)
    assert len(kodi.asked) == 1
