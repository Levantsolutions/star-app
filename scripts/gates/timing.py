"""The tests' one timing helper (D-320): the least of a few timings on this process's CPU clock, retried with a pause
between tries.

A gate's linear-time test runs a large input once and checks it under a bound. On a busy host one timing can be slow
for reasons that have nothing to do with the gate, so the test takes the least of up to [tries] timings and stops at
the first under [bound]: the verdict of the best of them. D-275 had five back-to-back tries, and a slow spell of the
host could outlast all five, so the tries are now spaced: a pause that grows with each try (0.25 s, 0.5 s, ...) lets
the spell pass. The inputs and the bounds are the tests' own and unchanged (G10); a gate that is slow every time still
fails, as each of its tries is over the bound.
D-343 (R2): the clock is this process's CPU clock (time.process_time), which other processes' load does not advance,
as D-274 timed its tests; the pause between tries still lets a slow spell of the host pass. Every caller times the
gates' own work in this process.
Standard library only.
"""
import time

PAUSE = 0.25  # seconds before the second try; then twice, three times, ...


def least_time(run, bound: float = 1.5, tries: int = 5, pause: float = PAUSE) -> float:
    """The least of up to [tries] CPU-clock timings of [run](), stopping at the first under [bound]."""
    best = float("inf")
    for attempt in range(tries):
        if attempt:
            time.sleep(pause * attempt)
        began = time.process_time()
        run()
        best = min(best, time.process_time() - began)
        if best < bound:
            break
    return best
