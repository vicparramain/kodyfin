"""Inicio fresh after hours asleep: when the service brings Inicio back to its top (kodyfin.freshstart)."""

from kodyfin.freshstart import ASLEEP, BACK, WAIT, Watch

HOUR = 3600


def test_a_long_sleep_makes_it_due_at_the_wake():
    watch = Watch(0)
    watch.sleep(100)
    watch.wake(100 + ASLEEP - 1)
    assert not watch.due  # a short nap: Inicio stays as it was
    watch.sleep(10 * HOUR)
    watch.wake(10 * HOUR + ASLEEP)
    assert watch.due
    watch.done()
    watch.wake(20 * HOUR)
    assert not watch.due  # a wake with no sleep before it says nothing


def test_a_frozen_loop_counts_as_a_sleep():
    watch = Watch(0)
    watch.tick(0.5, 1)
    watch.tick(1.0, 2)
    assert not watch.due
    watch.tick(1.0 + ASLEEP, 3)
    assert watch.due


def test_hours_without_a_key_make_the_next_key_bring_it():
    watch = Watch(0)
    for second in range(0, 3 * HOUR, 600):
        watch.tick(second, second)
    assert not watch.idle_long
    watch.tick(ASLEEP, ASLEEP)
    assert watch.idle_long and not watch.due
    watch.tick(ASLEEP + 0.5, ASLEEP + 0.5)  # still nobody
    assert not watch.due
    watch.tick(ASLEEP + 1, BACK - 1)  # a key
    assert watch.due and not watch.idle_long


def test_the_screensaver_ending_brings_it_at_once():
    watch = Watch(0)
    watch.tick(ASLEEP, ASLEEP)
    watch.screensaver_ended(ASLEEP + 1)
    assert watch.due
    other = Watch(0)
    other.screensaver_ended(10)
    assert not other.due  # after a short idle the screensaver ending changes nothing


def test_a_due_reset_waits_a_minute_for_the_player_or_a_dialog():
    watch = Watch(0)
    watch.sleep(0)
    watch.wake(ASLEEP)
    assert not watch.expired(ASLEEP + WAIT)
    assert watch.expired(ASLEEP + WAIT + 1)
    watch.done()
    assert not watch.due and not watch.expired(ASLEEP + 10 * WAIT)


def test_the_screensaver_holds_it_however_long():
    watch = Watch(0)
    watch.sleep(0)
    watch.wake(ASLEEP)
    for minutes in range(1, 30):
        watch.hold(ASLEEP + 60 * minutes)
    assert watch.due and not watch.expired(ASLEEP + 29 * 60 + WAIT)
    Watch(0).hold(10)  # nothing due: nothing held
