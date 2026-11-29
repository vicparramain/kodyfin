"""Calls run at once in threads.

Not concurrent.futures: importing it (with the logging it pulls in) took 0.2 to 0.65 s on
the TV, longer than most plugin calls. A thread per call is all the plugin needs.
"""

import threading


class Job(threading.Thread):
    """call(*args) in its own thread, started at once; result() waits for it and returns its
    value or raises its error."""

    def __init__(self, call, *args):
        super(Job, self).__init__()
        self.daemon = True
        self._call, self._args, self._value, self._error = call, args, None, None
        self.start()

    def run(self):
        try:
            self._value = self._call(*self._args)
        except Exception as error:  # raised again by result()
            self._error = error

    def result(self):
        self.join()
        if self._error is not None:
            raise self._error
        return self._value


def each(call, items, at_once=6):
    """[call(item) for item in items], at most at_once of them running together."""
    items, results = list(items), []
    for start in range(0, len(items), at_once):
        batch = [Job(call, item) for item in items[start:start + at_once]]
        results.extend(job.result() for job in batch)
    return results
