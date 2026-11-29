"""The series the user watches: the ledger, Nuevo episodio and Nueva temporada, Próximamente and the
notice on Inicio (kodyfin.following)."""

import datetime
import json

from kodyfin import following
from kodyfin.discovery import Catalog
from kodyfin.serverindex import genre_text

NOW = datetime.datetime(2026, 11, 29, 20, 0, 0)
TODAY = NOW.date()


def at(days_ago, hour=20):
    return following.stamp(NOW - datetime.timedelta(days=days_ago, hours=20 - hour))


def episode(series, season, days_ago, played=True):
    return {"Id": "e-{}-{}-{}".format(series, season, days_ago), "Type": "Episode", "SeriesId": series,
            "ParentIndexNumber": season, "UserData": {"Played": played, "LastPlayedDate": at(days_ago)}}


def series_row(item_id, library="series", key=None, added=None):
    return (item_id, library, "Series", "Title " + item_id, 2025, item_id, added or at(30), 0,
            key or "Series:tmdb:" + (key or item_id), genre_text(["Drama"]), 7.5)


def catalog():
    return Catalog([series_row("orilla"), series_row("orilla-anime", library="anime", key="Series:tmdb:orilla"),
                    series_row("cobalto"), series_row("ciervo"), series_row("fav")])


class Spanish(following.Texts):
    episode = "Nuevo episodio {when}"
    season = "Nueva temporada {when}"
    today = "hoy"
    tomorrow = "mañana"
    weekday = "el {weekday} {day}"
    date = "el {day} de {month}"
    date_year = "el {day} de {month} de {year}"
    weekdays = "lunes martes miércoles jueves viernes sábado domingo"
    months = "enero febrero marzo abril mayo junio julio agosto septiembre octubre noviembre diciembre"
    reference = "T{season} · E{episode}"
    one = "Nuevo episodio de {title}"
    one_season = "Nueva temporada de {title}"
    two = "Nuevos episodios de {first} y {second}"
    more = "Nuevos episodios de {first} y {count} series más"


# ----- the ledger ---------------------------------------------------------------------------

def test_the_ledger_knows_when_each_series_was_watched_and_its_highest_season():
    found = catalog()
    played = [episode("orilla", 1, 40), episode("orilla-anime", 2, 3), episode("orilla", 2, 9),
              episode("cobalto", 2, 100), episode("unknown", 1, 1), {"Id": "x", "SeriesId": "ciervo", "UserData": {}}]
    entries = following.build(found.titles, found.group_of, played, ["fav"], NOW)
    orilla = entries["Series:tmdb:orilla"]
    assert orilla == {"watched": at(3), "season": 2, "follow": True}  # its two copies are one title
    assert entries["Series:tmdb:cobalto"] == {"watched": at(100), "season": 2}  # not lately: not followed
    assert entries["Series:tmdb:fav"] == {"follow": True}  # in Mi lista, never played: no label, Próximamente
    assert "Series:tmdb:ciervo" not in entries  # no play date
    copies = following.by_copy(entries, found.titles)
    assert copies["orilla"] is copies["orilla-anime"] and "unknown" not in copies


def test_the_newest_episode_is_asked_for_only_when_something_came_after():
    entry = {"watched": at(3)}
    assert following.wants_newest(entry, at(1)) and not following.wants_newest(entry, at(5))
    assert not following.wants_newest({}, at(1))


def test_after_an_episode_its_series_is_watched_at_once(tmp_path):
    path = str(tmp_path / following.FILENAME)
    assert not following.watched(path, ["a"], 2, NOW)  # no ledger yet: the daily work makes it
    following.write(path, {"version": 1, "series": {"a": {"watched": at(9), "season": 3, "newest": [at(1), 3],
                                                          "next": ["2026-12-04", 3, 7]},
                                                    "b": {"watched": at(9), "season": 3}}})
    assert following.watched(path, ["a", "b"], 1, NOW)
    series = following.load(path)
    assert series["a"] == series["b"] == {"watched": following.stamp(NOW), "season": 3, "follow": True,
                                          "next": ["2026-12-04", 3, 7]}  # a rewatch of season 1 keeps 3


def test_a_ledger_of_another_server_or_layout_reads_as_none(tmp_path):
    path = tmp_path / following.FILENAME
    path.write_text(json.dumps({"version": 1, "source": "other", "series": {"a": {}}}), encoding="utf-8")
    assert following.load(str(path), "mine") == {} and following.load(str(path)) == {"a": {}}
    path.write_text(json.dumps({"version": 9, "series": {"a": {}}}), encoding="utf-8")
    assert following.load(str(path)) == {}
    assert following.load(str(tmp_path / "none.json")) == {}


# ----- labels -------------------------------------------------------------------------------

def test_a_series_card_is_new_while_what_came_after_its_last_watch_is_unseen():
    entry = {"watched": at(5), "season": 2}
    assert following.label(entry, at(2), NOW) == "episode"
    assert following.label(entry, at(6), NOW) == ""  # it came before the last watch
    assert following.label(entry, at(2), NOW, unplayed=0) == ""  # seen elsewhere since
    assert following.label(entry, at(2), NOW, played=True) == ""
    assert following.label({"watched": at(30)}, at(following.FRESH_DAYS + 1), NOW) == ""  # too long ago
    assert following.label(None, at(2), NOW) == "" and following.label({"follow": True}, at(2), NOW) == ""
    assert following.label(entry, None, NOW) == ""


def test_a_series_card_says_nueva_temporada_by_the_newest_episode_the_daily_work_saw():
    entry = {"watched": at(5), "season": 2, "newest": [at(2), 3]}
    assert following.label(entry, at(2), NOW) == "season"
    assert following.label(dict(entry, newest=[at(2), 2]), at(2), NOW) == "episode"
    # Something came after the daily work looked: an episode, as far as the card can tell
    assert following.label(entry, at(0), NOW) == "episode"


def test_a_seguir_viendo_card_goes_by_its_own_episode():
    entry = {"watched": at(5), "season": 2}
    assert following.label(entry, at(1), NOW, season=3) == "season"
    assert following.label(entry, at(1), NOW, season=2) == "episode"
    assert following.label(entry, at(9), NOW, season=3) == ""  # an old episode the user is behind on


def test_label_widths_fit_their_text():
    assert following.label_width("NUEVO EPISODIO") == 148
    assert following.label_width("NUEVA TEMPORADA") == 160
    assert following.label_width("NEW EPISODE") == 120 and following.label_width("NEW SEASON") == 112


# ----- Próximamente -------------------------------------------------------------------------

def test_when_the_next_episode_comes_said_as_a_person_would():
    def line(date, season=2, episode=7, follow=True):
        return following.upcoming({"follow": follow, "next": [date, season, episode]}, TODAY, Spanish())
    assert line("2026-11-29") == ("Nuevo episodio hoy", "T2 · E7")
    assert line("2026-11-30") == ("Nuevo episodio mañana", "T2 · E7")
    assert line("2026-12-04") == ("Nuevo episodio el viernes 4", "T2 · E7")
    assert line("2026-12-12") == ("Nuevo episodio el 12 de diciembre", "T2 · E7")
    assert line("2027-01-08") == ("Nuevo episodio el 8 de enero de 2027", "T2 · E7")
    assert line("2026-12-04", season=3, episode=1) == ("Nueva temporada el viernes 4", "T3 · E1")
    assert line("2026-12-04", season=1, episode=1)[0] == "Nuevo episodio el viernes 4"
    assert line("2026-11-28") == ("", "")  # due: its label says when it arrives
    assert line("2026-12-04", follow=False) == ("", "")
    assert following.upcoming({"follow": True}, TODAY, Spanish()) == ("", "")
    assert following.upcoming(None, TODAY, Spanish()) == ("", "")


# ----- the notice ---------------------------------------------------------------------------

def test_the_notice_names_what_arrived_once():
    cards = [("e1", "Orilla Norte", "episode"), ("e2", "Cobalto", "season"), ("e3", "Ámbar", "")]
    found = following.arrivals(cards, ["e2"])
    assert found == [("e1", "Orilla Norte", "episode")]
    assert following.notice(found, Spanish()) == "Nuevo episodio de Orilla Norte"
    assert following.notice([cards[1]], Spanish()) == "Nueva temporada de Cobalto"
    assert following.notice(cards[:2], Spanish()) == "Nuevos episodios de Orilla Norte y Cobalto"
    assert following.notice(cards[:2] + [("e4", "Ciervo", "episode")], Spanish()) == \
        "Nuevos episodios de Orilla Norte y 2 series más"
    assert following.notice([], Spanish()) == ""


def test_the_notified_episodes_are_kept_a_while(tmp_path):
    path = str(tmp_path / following.NOTIFIED)
    assert following.load_notified(path) == []
    following.save_notified(path, ["e{}".format(n) for n in range(following.NOTIFIED_KEEP + 5)])
    kept = following.load_notified(path)
    assert len(kept) == following.NOTIFIED_KEEP and kept[-1] == "e{}".format(following.NOTIFIED_KEEP + 4)
