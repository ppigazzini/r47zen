# A script the mutation spot-checks run, not a package module.
# ruff: noqa: INP001
"""The two steps mutation_spot_check.sh and native_mutation_spot_check.sh share.

replace-once -- FILE OLD NEW
    Replace the one occurrence of OLD in FILE with NEW. OLD found any other
    number of times is an error: the mutant no longer applies. The -- keeps a
    text that starts with a dash an operand.

junit-verdict RESULTS
    Print KILLED when the JUnit results XML counts a failure or an error,
    SURVIVED when it counts neither, and NOTESTS when it ran no test. Gradle's
    exit status cannot tell a failed test from a class that matched nothing.

Exit status: 0 done; 1 an error.
"""

from __future__ import annotations

import argparse
import sys

# The results are this build's own test report, not foreign input, and the
# scripts run the system python3 -I, which has no defusedxml.
import xml.etree.ElementTree as ET
from pathlib import Path


def replace_once(path: Path, old: str, new: str) -> str | None:
    """Replace the one occurrence of old; return an error, or None."""
    text = path.read_text(encoding="utf-8")
    count = text.count(old)
    if count != 1:
        return f"the mutant's text occurs {count} times in {path}, not once: {old}"
    path.write_text(text.replace(old, new, 1), encoding="utf-8")
    return None


def junit_verdict(results: Path) -> str:
    """Return KILLED, SURVIVED, or NOTESTS for a JUnit results XML."""
    root = ET.parse(results).getroot()  # noqa: S314 - see the import
    if int(root.get("tests", "0")) == 0:
        return "NOTESTS"
    failed = int(root.get("failures", "0")) + int(root.get("errors", "0"))
    return "KILLED" if failed > 0 else "SURVIVED"


def main(argv: list[str] | None = None) -> int:
    """Run the step the arguments name."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    steps = parser.add_subparsers(dest="step", required=True)
    replace = steps.add_parser("replace-once", help="apply a mutant")
    replace.add_argument("file", type=Path)
    replace.add_argument("old")
    replace.add_argument("new")
    verdict = steps.add_parser("junit-verdict", help="score a mutant")
    verdict.add_argument("results", type=Path)
    args = parser.parse_args(argv)
    if args.step == "junit-verdict":
        sys.stdout.write(f"{junit_verdict(args.results)}\n")
        return 0
    error = replace_once(args.file, args.old, args.new)
    if error:
        sys.stderr.write(f"{error}\n")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
