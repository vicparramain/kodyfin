"""Tests run the shared module on the computer, without Kodi."""

import json
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "addons" / "script.module.kodyfin" / "lib"))

FIXTURES = Path(__file__).resolve().parent / "fixtures"


@pytest.fixture(autouse=True)
def gemini_turn_without_waiting(monkeypatch):
    """The service's Gemini turn (kodyfin.ai.TURN) keeps TURN_GAP seconds between requests and is
    shared by the whole interpreter: in tests it starts fresh and never sleeps, or every test that
    asks Gemini twice would wait 4 s of real time. Tests of the turn itself build their own Turn
    with a fake clock."""
    from kodyfin import ai
    monkeypatch.setattr(ai.TURN, "next_at", None)
    monkeypatch.setattr(ai.TURN, "sleep", lambda seconds: None)


@pytest.fixture
def fixture():
    """Load a sanitised response recorded by tools/record_fixtures.py."""
    def load(name):
        return json.loads((FIXTURES / (name + ".json")).read_text(encoding="utf-8"))
    return load


@pytest.fixture
def spanish():
    from kodyfin.present import Texts
    texts = Texts()
    texts.movie = "Película"
    texts.show = "Serie"
    texts.next_up = "Siguiente"
    texts.season_episode = "T{season} · E{episode}"
    texts.episode_ref = "T{season} E{episode}"
    texts.episode_title = "«{title}»"
    texts.hours = "{hours} h"
    texts.remaining = "quedan {time}"
    texts.decimal = ","
    texts.play = "Reproducir"
    texts.resume_from = "Reanudar desde {time}"
    texts.from_start = "Desde el principio"
    texts.trailer = "Tráiler"
    texts.version = "Versión"
    texts.continue_with = "Seguir con {ref}"
    texts.watch_episode = "Ver {ref}"
    texts.season = "Temporada {number}"
    texts.specials = "Especiales"
    texts.seasons = "{count} temporadas"
    texts.one_season = "1 temporada"
    texts.seen = "visto"
    texts.aired = "Emitido el {date}"
    texts.date = "{day} {month} {year}"
    texts.months = "ene feb mar abr may jun jul ago sep oct nov dic"
    texts.directed = "Dirección {names}"
    texts.written = "Guion {names}"
    texts.cast_label = "Reparto"
    texts.watching_now = "Viendo ahora"
    texts.episodes_count = "{count} episodios"
    texts.one_episode = "1 episodio"
    texts.chapter_number = "Capítulo {number}"
    texts.role = "como {role}"
    texts.as_himself = "como él mismo"
    texts.as_herself = "como ella misma"
    texts.host = "Presentación"
    texts.cohost = "Copresentación"
    texts.narrator = "Narración"
    texts.voice = "Voz"
    texts.voiced = "{role} (voz)"
    texts.additional_voices = "Voces adicionales"
    texts.judge = "Jurado"
    texts.contestant = "Concursante"
    texts.various = "Varios personajes"
    texts.mark_seen = "Marcar como vista"
    texts.mark_unseen = "Marcar como no vista"
    texts.my_list = "Mi lista"
    texts.rate = "Valorar"
    texts.thousands = "."
    texts.movies_count = "{count} películas"
    texts.one_movie = "1 película"
    texts.shows_count = "{count} series"
    texts.one_show = "1 serie"
    return texts


def fake_image_url(item_id, kind, tag, index=None, **size):
    return "img://{}/{}{}".format(item_id, kind, "" if index is None else "/{}".format(index))
