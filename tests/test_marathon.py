"""Plan de maratón (kodyfin.marathon): goals, where a plan stands, what the UI says. Invented ids and
titles; dates in local time through an injected localtime (UTC here)."""

import datetime
import time

from kodyfin import following, marathon

TODAY = datetime.date(2026, 12, 2)  # a Wednesday
HOUR = 60 * 60 * 10 ** 7  # ticks
UTC = time.gmtime


def spanish():
    days = following.Texts()
    days.today, days.tomorrow = "hoy", "mañana"
    days.weekday, days.date = "el {weekday} {day}", "el {day} de {month}"
    days.date_year = "el {day} de {month} de {year}"
    days.weekdays = "lunes martes miércoles jueves viernes sábado domingo"
    days.months = "enero febrero marzo abril mayo junio julio agosto septiembre octubre noviembre diciembre"
    words = marathon.Texts()
    words.premiere, words.until, words.per_day = "Estreno de la T{season}, {when}", "hasta {when}", "{count} al día"
    words.minutes, words.hours, words.left = "unos {minutes} min", "unas {hours} h", "Te quedan {count} episodios"
    words.one_a_day, words.many_a_day = "1 episodio al día", "{count} episodios al día"
    words.to_go, words.today = "{count} por ver {until}", "Hoy llevas {done} de {share}"
    words.notice_one, words.notice_many = "Hoy te toca uno de {title}", "Hoy te tocan {count} de {title}"
    words.finished, words.decimal, words.days = "Has terminado {title} a tiempo", ",", days
    return words


def episode(number, season=1, minutes=45, played=False, last="", position=0):
    user = {"Played": played, "PlaybackPositionTicks": position}
    if last:
        user["LastPlayedDate"] = last
    return {"Id": "ep-{}-{}".format(season, number), "ParentIndexNumber": season, "IndexNumber": number,
            "RunTimeTicks": minutes * 60 * 10 ** 7, "UserData": user}


def plan(last="2026-12-10", start="ep-1-1"):
    return {"version": 1, "series": "series-orilla", "title": "Orilla Norte", "start": start, "last": last,
            "season": 3, "made": "2026-12-02", "noticed": "2026-12-01"}


def test_goals_offer_the_premiere_eve_then_spans_with_a_pace_of_their_own():
    minutes = marathon.durations([episode(n) for n in range(1, 15)])  # 14 left, 45 min each
    coming = marathon.premiere(("2026-12-11", 3, 1), TODAY)
    assert coming == (datetime.date(2026, 12, 11), 3)
    goals = marathon.goals(minutes, TODAY, coming)
    # The premiere's eve: 9 days from today, both included, 2 a day
    assert goals[0] == marathon.Goal(datetime.date(2026, 12, 10), 9, 2, 90, 3)
    # Three days (5 a day), a week (2 a day: the premiere's pace, but its own day), two weeks (1 a day): then
    # an episode a day is enough, and nothing longer is offered
    assert [(goal.days, goal.share) for goal in goals[1:]] == [(3, 5), (7, 2), (14, 1)]
    words = spanish()
    assert marathon.goal_label(goals[0], TODAY, words) == "Estreno de la T3, el 11 de diciembre"
    assert marathon.goal_label(goals[2], TODAY, words) == "Hasta el martes 8"
    assert marathon.goal_value(goals[0], words) == "2 al día · unos 90 min"
    assert marathon.summary(goals[0], TODAY, words) == "2 episodios al día, unos 90 min, hasta el 10 de diciembre"
    assert marathon.left_line(minutes, words) == "Te quedan 14 episodios, unas 10,5 h"


def test_goals_leave_out_days_too_long_and_paces_already_offered():
    minutes = marathon.durations([episode(n, minutes=60) for n in range(1, 41)])  # 40 hours
    goals = marathon.goals(minutes, TODAY)
    # Three days would take 14 hours a day; 21 and 30 days both ask 2 a day: the first of them alone
    assert [(goal.days, goal.share) for goal in goals] == [(7, 6), (14, 3), (21, 2), (60, 1)]
    assert all(goal.minutes <= marathon.LONGEST_DAY for goal in goals)


def test_premiere_is_a_later_season_first_episode_from_tomorrow_on():
    assert marathon.premiere(("2026-12-11", 3, 2), TODAY) is None  # a season under way
    assert marathon.premiere(("2026-12-11", 1, 1), TODAY) is None  # a new series
    assert marathon.premiere(("2026-12-02", 3, 1), TODAY) is None  # today: no eve left
    assert marathon.premiere(["2026-12-03", 2, 1], TODAY) == (datetime.date(2026, 12, 3), 2)
    assert marathon.premiere(None, TODAY) is None
    # The eve is today: the whole of it today
    goal = marathon.goals(marathon.durations([episode(1), episode(2)]), TODAY, (datetime.date(2026, 12, 3), 2))[0]
    assert (goal.days, goal.share) == (1, 2)


def test_durations_take_what_is_left_of_one_begun_and_the_average_for_one_unknown():
    begun = episode(1, minutes=50, position=20 * 60 * 10 ** 7)
    unknown = dict(episode(2), RunTimeTicks=None)
    assert marathon.durations([begun, unknown, episode(3, minutes=40)]) == [30, 45, 40]
    assert marathon.durations([dict(episode(1), RunTimeTicks=None)]) == [0]


def test_duration_words():
    words = spanish()
    assert marathon.duration(0, words) == ""
    assert marathon.duration(2, words) == "unos 5 min"
    assert marathon.duration(88, words) == "unos 90 min"
    assert marathon.duration(117, words) == "unos 115 min"
    assert marathon.duration(120, words) == "unas 2 h"
    assert marathon.duration(155, words) == "unas 2,5 h"


def test_progress_follows_what_was_watched_and_the_share_adjusts():
    words = spanish()
    # Nine days from today to the plan's last day; specials do not count
    episodes = [episode(n) for n in range(1, 19)] + [episode(1, season=0)]
    state = marathon.progress(plan(), episodes, TODAY, UTC)
    assert state == marathon.Progress(18, 0, 2, 9, datetime.date(2026, 12, 10))
    assert marathon.notice(state, "Orilla Norte", words) == "Hoy te tocan 2 de Orilla Norte"
    # One watched today (on the phone, at 23:30 UTC yesterday it would not count): one to go today
    episodes[0] = episode(1, played=True, last="2026-12-02T20:15:00.0000000Z")
    episodes[1] = episode(2, played=True, last="2026-12-01T23:30:00.0000000Z")
    state = marathon.progress(plan(), episodes, TODAY, UTC)
    assert (state.left, state.done, state.share) == (16, 1, 2)
    assert marathon.notice(state, "Orilla Norte", words) == "Hoy te toca uno de Orilla Norte"
    assert marathon.status(state, TODAY, words) == "Hoy llevas 1 de 2 · 16 por ver hasta el 10 de diciembre"
    # Behind: three days later with nothing more watched, the days left take more
    behind = marathon.progress(plan(), episodes, TODAY + datetime.timedelta(days=3), UTC)
    assert (behind.left, behind.done, behind.days, behind.share) == (16, 0, 6, 3)
    # Ahead: today's share watched and more, nothing left to say today
    for number in range(3, 7):
        episodes[number - 1] = episode(number, played=True, last="2026-12-02T21:00:00Z")
    ahead = marathon.progress(plan(), episodes, TODAY, UTC)
    assert (ahead.left, ahead.done) == (12, 5)
    assert marathon.notice(ahead, "Orilla Norte", words) == ""
    assert marathon.status(ahead, TODAY, words).startswith("Hoy llevas 5 de 5")
    assert marathon.progress(plan(), episodes, TODAY + datetime.timedelta(days=1), UTC).share == 2


def test_local_day_follows_the_local_time():
    late = "2026-12-02T23:30:00.0000000Z"
    assert marathon.local_day(late, UTC) == TODAY
    plus_one = lambda seconds: time.gmtime(seconds + 3600)  # noqa: E731 (a zone an hour ahead)
    assert marathon.local_day(late, plus_one) == TODAY + datetime.timedelta(days=1)
    assert marathon.local_day("", UTC) is None


def test_a_plan_ends_done_or_past_its_day():
    done = [episode(n, played=True, last="2026-11-30T20:00:00Z") for n in range(1, 4)]
    state = marathon.progress(plan(), done, TODAY, UTC)
    assert marathon.over(state) and marathon.finished(state)
    late = marathon.progress(plan(last="2026-12-01"), [episode(1)], TODAY, UTC)
    assert marathon.over(late) and not marathon.finished(late)
    running = marathon.progress(plan(), [episode(1)], TODAY, UTC)
    assert not marathon.over(running)


def test_the_plan_file(tmp_path):
    path = str(tmp_path / "profile" / marathon.FILENAME)
    assert marathon.load(path) is None
    goal = marathon.Goal(datetime.date(2026, 12, 10), 9, 2, 90, 3)
    made = marathon.make("series-orilla", "Orilla Norte", "ep-1-1", goal, TODAY)
    marathon.save(path, made)
    assert marathon.load(path) == made
    assert marathon.last_day(made) == datetime.date(2026, 12, 10)
    # Told as it was made: Inicio's notice waits for tomorrow
    assert not marathon.notice_due(made, TODAY)
    assert marathon.notice_due(made, TODAY + datetime.timedelta(days=1))
    marathon.save(path, dict(made, version=99))
    assert marathon.load(path) is None
    marathon.clear(path)
    marathon.clear(path)
    assert marathon.load(path) is None


def test_lead_puts_the_series_first():
    cards = [("film-a", None), ("ep-x", "series-cobalto"), ("ep-y", "series-orilla"), ("ep-z", "series-dunas")]
    led, found = marathon.lead(cards, "series-orilla", lambda card: card[1])
    assert found and [card[0] for card in led] == ["ep-y", "film-a", "ep-x", "ep-z"]
    same, found = marathon.lead(cards, "series-ninguna", lambda card: card[1])
    assert not found and same == cards


def test_day_words_are_following_s():
    words = spanish().days
    assert following.day_words(TODAY, TODAY, words) == "hoy"
    assert following.day_words(TODAY + datetime.timedelta(days=1), TODAY, words) == "mañana"
    assert following.day_words(datetime.date(2026, 12, 4), TODAY, words) == "el viernes 4"
    assert following.day_words(datetime.date(2027, 1, 2), TODAY, words) == "el 2 de enero de 2027"


def test_the_button_s_two_labels_pad_to_one_width():
    """Plan de maratón and Tu maratón take one width (kodyfin.pages pads the shorter), so the buttons after it
    never move as a plan starts or ends: with whole spaces alone (6 px), as a padding with thin and hair
    spaces (Maratón en marcha, Maratón activo) left the row a pixel off on the PC."""
    import re
    from pathlib import Path

    from kodyfin import pages
    po = (Path(__file__).resolve().parent.parent / "addons" / "plugin.video.kodyfin" / "resources" / "language"
          / "resource.language.es_es" / "strings.po").read_text(encoding="utf-8")
    off, on = (re.search(r'msgctxt "#{}"\s+msgid "[^"]*"\s+msgstr "([^"]*)"'.format(number), po).group(1)
               for number in (31160, 31161))
    assert (off, on) == ("Plan de maratón", "Tu maratón")
    assert pages._drawn(pages.button_text(off, "", (on,))) == pages._drawn(pages.button_text(on, "", (off,)))
    thin_or_hair = {"\u2009", "\u200a"}
    assert not set(pages.button_text(on, "", (off,)) + pages.button_text(off, "", (on,))) & thin_or_hair
