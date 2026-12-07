"""Fail the contract suite on a skip it does not excuse by name.

A skipped test has proven nothing, and pytest counts it toward a passing run.
This plugin fails the run on a skip, of a test or of a whole module, that
`EXCUSED_SKIPS` does not name, and lists each with its reason. pytest itself
fails a run that collects no test, with exit status 5.
"""

from __future__ import annotations

from typing import Final

import pytest

# Skips the suite accepts, by node id, each with the reason. A skip not named
# here fails the run.
EXCUSED_SKIPS: Final[dict[str, str]] = {}


class _SkipGate:
    """Collect every unexcused skip, then fail the session on any."""

    def __init__(self) -> None:
        self.unexcused: list[str] = []

    def _record(self, report: pytest.TestReport | pytest.CollectReport) -> None:
        if report.skipped and report.nodeid not in EXCUSED_SKIPS:
            longrepr = report.longrepr
            reason = longrepr[2] if isinstance(longrepr, tuple) else str(longrepr)
            self.unexcused.append(f"{report.nodeid}: {reason}")

    def pytest_runtest_logreport(self, report: pytest.TestReport) -> None:
        self._record(report)

    def pytest_collectreport(self, report: pytest.CollectReport) -> None:
        self._record(report)

    def pytest_sessionfinish(self, session: pytest.Session) -> None:
        if self.unexcused and session.exitstatus == pytest.ExitCode.OK:
            session.exitstatus = pytest.ExitCode.TESTS_FAILED

    def pytest_terminal_summary(
        self,
        terminalreporter: pytest.TerminalReporter,
    ) -> None:
        if self.unexcused:
            terminalreporter.section(
                "skipped, and EXCUSED_SKIPS does not name",
                red=True,
            )
            for line in self.unexcused:
                terminalreporter.line(line)


def pytest_configure(config: pytest.Config) -> None:
    """Register the skip gate for this run."""
    config.pluginmanager.register(_SkipGate(), "r47-skip-gate")
