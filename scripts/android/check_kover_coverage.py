# A script coverage_gate.sh runs, not a package module.
# ruff: noqa: INP001
"""Grade a Kover XML report: total line coverage and the fully covered seams.

coverage_gate.sh runs this on the release unit tests' report. It fails when the
report's total line coverage is below the floor, or when a seam class has a
missed line, no covered line, or is missing from the report. A seam with no
executable line would read as 0 of 0, which percent() counts as 100, so a seam
emptied by a refactor fails as not exercised.

Exit status: 0 passed; 1 a violation, a report with no total LINE counter, or a
LINE counter without both counts.
"""

from __future__ import annotations

import argparse
import sys

# The report is this build's own Kover output, not foreign input, and the gate
# runs on the system python3 -I, which has no defusedxml.
import xml.etree.ElementTree as ET


def line_counter(element: ET.Element) -> tuple[int, int] | None:
    """Return an element's LINE counter as (missed, covered), or None."""
    for counter in element.findall("counter"):
        if counter.get("type") == "LINE":
            missed, covered = counter.get("missed"), counter.get("covered")
            if missed is None or covered is None:
                message = f"a LINE counter lacks a count: {counter.attrib}"
                raise ValueError(message)
            return int(missed), int(covered)
    return None


def percent(missed: int, covered: int) -> float:
    """Return covered lines as a percentage; 0 of 0 counts as 100."""
    total = missed + covered
    return 100.0 if total == 0 else 100.0 * covered / total


def violations(
    root: ET.Element,
    min_total: float,
    seams: set[str],
) -> list[str]:
    """Print the coverage read and return each rule the report breaks."""
    total = line_counter(root)
    if total is None:
        return ["the report has no report-level LINE counter"]
    total_pct = percent(*total)
    sys.stdout.write(
        f"total line coverage: {total_pct:.2f}% (floor {min_total:.0f}%)\n",
    )
    failures = []
    if total_pct < min_total:
        failures.append(
            f"total line coverage {total_pct:.2f}% is below the {min_total:.0f}% floor",
        )
    found = set()
    for cls in root.iter("class"):
        name = cls.get("name")
        if name not in seams:
            continue
        found.add(name)
        missed, covered = line_counter(cls) or (0, 0)
        pct = percent(missed, covered)
        sys.stdout.write(
            f"seam {name}: {pct:.2f}% line ({covered}/{covered + missed})\n",
        )
        if missed != 0:
            failures.append(
                f"{name} is not fully line-covered ({pct:.2f}%, {missed} missed)",
            )
        elif covered == 0:
            failures.append(
                f"{name} has no covered lines (seam not exercised or emptied)",
            )
    failures.extend(
        f"seam class {name} not found in the coverage report"
        for name in sorted(seams - found)
    )
    return failures


def main(argv: list[str] | None = None) -> int:
    """Parse the arguments, grade the report, and return the exit status."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--report", required=True, help="the Kover XML report")
    parser.add_argument(
        "--min-total",
        required=True,
        type=float,
        help="the floor, in percent",
    )
    parser.add_argument(
        "--seam",
        action="append",
        default=[],
        help="a class, named as the report names it, held at full line coverage",
    )
    args = parser.parse_args(argv)
    root = ET.parse(args.report).getroot()  # noqa: S314 - see the import
    try:
        failures = violations(root, args.min_total, set(args.seam))
    except ValueError as error:
        failures = [str(error)]
    if failures:
        sys.stdout.flush()
        for failure in failures:
            sys.stderr.write(f"VIOLATION: {failure}\n")
        return 1
    sys.stdout.write("Coverage gate passed.\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
