"""Run the contract suite's unittest modules, and fail on a skip.

A skipped test has proven nothing, and unittest counts it toward a passing run.
This runner runs the named modules as `python -m unittest` does and exits 1 on
a failure, an error, or a skip that `EXCUSED_SKIPS` does not name with its
reason, and 2 when it was given no test to run.

Usage: python -m r47_contracts._strict_unittest MODULE [MODULE ...]
"""

from __future__ import annotations

import sys
import unittest
from typing import Final

# Skips the suite accepts, by test id, each with the reason. A skip not named
# here fails the run.
EXCUSED_SKIPS: Final[dict[str, str]] = {}


def main(modules: list[str]) -> int:
    """Run `modules` and return the exit status the suite reports."""
    suite = unittest.defaultTestLoader.loadTestsFromNames(modules)
    if suite.countTestCases() == 0:
        sys.stderr.write("no test to run, so the suite proved nothing\n")
        return 2
    result = unittest.TextTestRunner(verbosity=1).run(suite)
    unexcused = [
        f"{test.id()}: {reason}"
        for test, reason in result.skipped
        if test.id() not in EXCUSED_SKIPS
    ]
    if unexcused:
        sys.stderr.write("skipped, and EXCUSED_SKIPS does not name:\n")
        sys.stderr.write("".join(f"  {line}\n" for line in unexcused))
    if not result.wasSuccessful() or unexcused:
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
