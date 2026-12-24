#!/usr/bin/env python3
"""Runs every gate test module (test_*.py in this folder, so a new one is never left out) and says, per module, how
many tests ran, each one that failed or erred, by name, and each one skipped, by name and reason (D-270, L-04).
Exit 1 when any test failed or erred, a module could not be loaded, or no test ran; with OSV_STRICT=1 (a release or
test build), a skipped test fails too: a check that did not run is no pass.

Usage: run_tests.py [module ...]   (default: every test_*.py here)
"""
import contextlib
import importlib
import os
import pathlib
import sys
import unittest

HERE = pathlib.Path(__file__).resolve().parent


def run(names: list[str], strict: bool) -> int:
    status = 0
    for name in names:
        try:
            importlib.import_module(name.split(".")[0])  # unittest would wrap an import error as one more test
            suite = unittest.defaultTestLoader.loadTestsFromName(name)
        except BaseException as e:  # an import error, or a module that exits, is a module whose tests never ran
            print(f"{name}: FAILED, cannot be loaded: {type(e).__name__}: {e}")
            status = 1
            continue
        with open(os.devnull, "w") as quiet, contextlib.redirect_stdout(quiet):  # what the tests print is theirs
            result = unittest.TextTestRunner(stream=quiet, verbosity=0).run(suite)
        bad = [(t, "FAIL") for t, _ in result.failures] + [(t, "ERROR") for t, _ in result.errors]
        bad += [(t, "UNEXPECTED SUCCESS") for t in result.unexpectedSuccesses]
        state = "OK" if not bad and result.testsRun else "FAILED"
        print(f"{name}: {state}, {result.testsRun} tests" + (f", {len(result.skipped)} skipped" if result.skipped else ""))
        for test, kind in bad:
            print(f"  {kind}: {test.id()}")
        for test, why in result.skipped:
            print(f"  SKIPPED: {test.id()}: {why}")
        if bad or not result.testsRun or (strict and result.skipped):
            status = 1
    return status


def main() -> None:
    sys.path.insert(0, str(HERE))
    os.chdir(HERE)
    names = sys.argv[1:] or sorted(p.stem for p in HERE.glob("test_*.py"))
    sys.exit(run(names, os.environ.get("OSV_STRICT") == "1"))


if __name__ == "__main__":
    main()
