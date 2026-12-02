"""Plan de maratón (spec: Experience additions): a series watched up to a goal day, so many episodes a day.

The series page's button offers the goals: the eve of the next season's premiere when TMDb dates one,
spans from today (three days, a week, two...) and a day picked, each with its pace and about how long a day
takes. The plan keeps the series, the episode it began at and its last day, in the plugin's profile
(FILENAME), never on the server or on Trakt:

  {"version": 1, "series": <series id>, "title": <its name>, "start": <the episode it began at>,
   "last": "2026-12-10", "season": <the premiere's season, 0 for a span or a day picked>,
   "made": "2026-12-02", "noticed": <the day Inicio's notice last said the day's share>}

Where it stands is worked out each time from the server's episodes from the start on (progress): those
not watched yet are left, and those watched today (their LastPlayedDate, in local time) count towards
today's share. So it follows what is watched anywhere, and the share adjusts by itself: today's is what
was left this morning over the days left, today's included, rounded up; behind, the days left take more,
ahead, less. While it runs, its series comes first in Seguir viendo (lead) and Inicio's notice says the
day's share once a day. One plan at a time: a new one replaces it.

Pure: the caller passes paths, dates, the episodes and the texts. No Kodi imports.
"""

import datetime
import json
import math
import os
import time
from collections import namedtuple

from .following import day_words, parse

VERSION = 1
FILENAME = "marathon.json"  # in the plugin's profile
MIN_LEFT = 2  # a plan needs this many episodes left
# The spans offered from today, today included, up to the first one an episode a day fills: a longer one
# would offer the same pace
SPANS = (3, 7, 14, 21, 30, 60, 90)
LONGEST_DAY = 360  # minutes: a span whose day takes longer is not offered (the premiere always is)
TICKS_A_MINUTE = 60 * 10 ** 7

# last: the plan's last day (a date); days: from today to it, both included; share: episodes a day;
# minutes: what the first day's share takes; season: the premiere's, 0 for a span or a day picked
Goal = namedtuple("Goal", "last days share minutes season")
# left: episodes not watched yet; done: watched today; share: today's; days: left with today's
Progress = namedtuple("Progress", "left done share days last")


class Texts(object):
    """Templates. English here; the plugin fills them from its strings.po. days: following.Texts, the
    words of a day (day_words)."""
    premiere = "Season {season} premiere, {when}"
    until = "until {when}"
    per_day = "{count} a day"
    minutes = "about {minutes} min"
    hours = "about {hours} h"
    left = "{count} episodes left"
    one_a_day = "1 episode a day"
    many_a_day = "{count} episodes a day"
    to_go = "{count} to go {until}"
    today = "Today {done} of {share}"
    notice_one = "One of {title} today"
    notice_many = "{count} of {title} today"
    finished = "You finished {title} on time"
    decimal = "."
    days = None


# ----- the plan's file ------------------------------------------------------------------------------

def load(path):
    """The plan, or None: none made, unreadable or of another layout."""
    try:
        with open(path, encoding="utf-8") as stored:
            plan = json.load(stored)
    except (OSError, ValueError):
        return None
    if not isinstance(plan, dict) or plan.get("version") != VERSION:
        return None
    if not (plan.get("series") and plan.get("start") and _date(plan.get("last"))):
        return None
    return plan


def save(path, plan):
    folder = os.path.dirname(path)
    if folder:
        os.makedirs(folder, exist_ok=True)
    temporary = path + ".tmp"
    with open(temporary, "w", encoding="utf-8") as stored:
        json.dump(plan, stored, ensure_ascii=False, separators=(",", ":"))
    os.replace(temporary, path)


def clear(path):
    try:
        os.remove(path)
    except OSError:
        pass


def make(series_id, title, start_id, goal, today):
    """A new plan to goal (Goal) from start_id, the episode the household is at. Inicio's notice waits
    for tomorrow: the plan was just told."""
    return {"version": VERSION, "series": series_id, "title": title, "start": start_id,
            "last": goal.last.isoformat(), "season": goal.season, "made": today.isoformat(),
            "noticed": today.isoformat()}


def last_day(plan):
    return _date((plan or {}).get("last"))


def notice_due(plan, today):
    """Whether Inicio's notice has yet to say today's share (once a day)."""
    return bool(plan) and plan.get("noticed") != today.isoformat()


# ----- the episodes ---------------------------------------------------------------------------------

def regular(episodes):
    """The episodes a plan counts, in the server's order: the specials (season 0) aside."""
    return [episode for episode in episodes or () if episode.get("ParentIndexNumber") != 0]


def pending(episodes):
    """The plan's episodes not watched yet, in order."""
    return [episode for episode in regular(episodes) if not _user(episode).get("Played")]


def durations(episodes):
    """The minutes each episode still takes: its runtime less where it was left; one without a runtime
    takes the others' average (nothing when none has one)."""
    known = [episode["RunTimeTicks"] for episode in episodes if episode.get("RunTimeTicks")]
    average = sum(known) / len(known) if known else 0
    return [max(0, (episode.get("RunTimeTicks") or average) - (_user(episode).get("PlaybackPositionTicks") or 0))
            / TICKS_A_MINUTE for episode in episodes]


def local_day(value, localtime=time.localtime):
    """The local date of a server moment (UTC, "2026-12-02T21:13:44.0000000Z"), or None."""
    moment = parse(value)
    if not moment:
        return None
    seconds = (moment - datetime.datetime(1970, 1, 1)).total_seconds()
    return datetime.date(*localtime(seconds)[:3])


# ----- goals ----------------------------------------------------------------------------------------

def share(left, days):
    """Episodes a day to watch left in days (today's included), rounded up."""
    return max(1, int(math.ceil(left / float(days)))) if days > 0 else left


def goal(minutes, today, last, season=0):
    """The plan to last (a date, today at the earliest) for the episodes left (minutes: durations'), or
    None for a day passed or nothing left."""
    days = (last - today).days + 1
    if days < 1 or not minutes:
        return None
    each = share(len(minutes), days)
    return Goal(last, days, each, sum(minutes[:each]), season)


def premiere(coming, today):
    """(day, season) of the next season's premiere from TMDb's next episode to air ((air date, season,
    episode): tmdb.Client.next_episode, the ledger's "next"), or None: only a season's first episode, but the
    first season's, from tomorrow on (the plan ends on its eve)."""
    if not isinstance(coming, (list, tuple)) or len(coming) != 3:
        return None
    air, season, episode = coming
    moment = parse(air)
    if not moment or episode != 1 or not isinstance(season, int) or season < 2 or moment.date() <= today:
        return None
    return moment.date(), season


def goals(minutes, today, coming=None):
    """The goals a series page offers for the episodes left (minutes: durations'): the premiere's eve first
    when TMDb dates one (coming: premiere's (day, season)), then the spans from today with a pace of their
    own, up to the first one an episode a day fills, none whose day takes longer than LONGEST_DAY."""
    out = []
    if coming:
        found = goal(minutes, today, coming[0] - datetime.timedelta(days=1), coming[1])
        if found:
            out.append(found)
    paces = set()
    for span in SPANS:
        found = goal(minutes, today, today + datetime.timedelta(days=span - 1))
        if not found:
            break
        if found.share not in paces and found.minutes <= LONGEST_DAY and all(g.last != found.last for g in out):
            out.append(found)
            paces.add(found.share)
        if found.share <= 1:
            break
    return out


# ----- where it stands --------------------------------------------------------------------------------

def progress(plan, episodes, today, localtime=time.localtime):
    """Where the plan stands today (Progress), from the server's episodes from its start on: left, those not
    watched yet; done, those watched today; share, today's (what was left this morning over the days left,
    today's included); days, those left with today's (under 1 once its last day has passed)."""
    last = last_day(plan)
    counted = regular(episodes)
    left = sum(1 for episode in counted if not _user(episode).get("Played"))
    done = sum(1 for episode in counted if _user(episode).get("Played")
               and local_day(_user(episode).get("LastPlayedDate"), localtime) == today)
    days = (last - today).days + 1 if last else 0
    return Progress(left, done, share(left + done, days) if days > 0 else 0, days, last)


def finished(state):
    """Every episode watched, by its last day."""
    return state.left == 0 and state.days >= 1


def over(state):
    """Nothing left, or its last day passed: the plan ends."""
    return state.left == 0 or state.days < 1


def lead(items, series_id, series_of):
    """items with the plan's series first (series_of(item): the series an item is of, or None), the rest in
    their order; and whether it was there."""
    for index, item in enumerate(items):
        if series_of(item) == series_id:
            return [item] + items[:index] + items[index + 1:], True
    return list(items), False


# ----- what the UI says ------------------------------------------------------------------------------

def duration(minutes, texts):
    """About how long: "unos 45 min" to five minutes under two hours, else "unas 2,5 h" to the half hour;
    "" when unknown."""
    if minutes <= 0:
        return ""
    rounded = max(5, int(5 * round(minutes / 5.0)))
    if rounded < 120:
        return texts.minutes.format(minutes=rounded)
    halves = int(round(minutes / 30.0))
    hours = str(halves // 2) + (texts.decimal + "5" if halves % 2 else "")
    return texts.hours.format(hours=hours)


def pace(count, texts):
    return texts.one_a_day if count == 1 else texts.many_a_day.format(count=count)


def until(day, today, texts):
    return texts.until.format(when=day_words(day, today, texts.days))


def goal_label(goal_, today, texts):
    """A goal's option: "Estreno de la T3, el viernes 11", "Hasta el martes 8"."""
    if goal_.season:
        return texts.premiere.format(season=goal_.season,
                                     when=day_words(goal_.last + datetime.timedelta(days=1), today, texts.days))
    return _capital(until(goal_.last, today, texts))


def goal_value(goal_, texts):
    """Its pace beside it: "2 al día · unos 90 min"."""
    return " · ".join(part for part in (texts.per_day.format(count=goal_.share), duration(goal_.minutes, texts))
                      if part)


def summary(goal_, today, texts):
    """The plan made, as its toast says it: "2 episodios al día, unos 90 min, hasta el jueves 10"."""
    return ", ".join(part for part in (pace(goal_.share, texts), duration(goal_.minutes, texts),
                                       until(goal_.last, today, texts)) if part)


def left_line(minutes, texts):
    """What is left: "Te quedan 14 episodios, unas 10 h"."""
    return ", ".join(part for part in (texts.left.format(count=len(minutes)), duration(sum(minutes), texts))
                     if part)


def status(state, today, texts):
    """A running plan on its page: "Hoy llevas 1 de 2 · 12 por ver hasta el jueves 10"."""
    return " · ".join((texts.today.format(done=state.done, share=max(state.share, state.done)),
                       texts.to_go.format(count=state.left, until=until(state.last, today, texts))))


def notice(state, title, texts):
    """Inicio's line for the day: "Hoy te tocan 2 de Orilla Norte", what is still to watch of today's share;
    "" once it is watched."""
    todo = state.share - state.done
    if todo <= 0 or state.left <= 0:
        return ""
    todo = min(todo, state.left)
    return texts.notice_one.format(title=title) if todo == 1 else texts.notice_many.format(count=todo, title=title)


def _capital(text):
    return text[:1].upper() + text[1:]


def _user(episode):
    return episode.get("UserData") or {}


def _date(value):
    try:
        return datetime.date(*(int(part) for part in str(value).split("-")))
    except (TypeError, ValueError):
        return None
