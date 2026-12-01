import time

import pytest

from kodyfin import jobs


def test_jobs_run_together_and_keep_their_order():
    # Six jobs of 0.2 s: one after another would take 1.2 s. The margin is wide, as a busy CI runner
    # starts threads slowly (0.05 s jobs against 0.25 s failed there now and then)
    start = time.perf_counter()
    assert jobs.each(lambda n: (time.sleep(0.2), n * 2)[1], range(6)) == [0, 2, 4, 6, 8, 10]
    assert time.perf_counter() - start < 0.9  # at once, not one after another


def test_a_jobs_error_comes_out_of_result():
    job = jobs.Job(int, "not a number")
    with pytest.raises(ValueError):
        job.result()
