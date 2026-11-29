import time

import pytest

from kodyfin import jobs


def test_jobs_run_together_and_keep_their_order():
    start = time.perf_counter()
    assert jobs.each(lambda n: (time.sleep(0.05), n * 2)[1], range(6)) == [0, 2, 4, 6, 8, 10]
    assert time.perf_counter() - start < 0.25  # at once, not one after another


def test_a_jobs_error_comes_out_of_result():
    job = jobs.Job(int, "not a number")
    with pytest.raises(ValueError):
        job.result()
