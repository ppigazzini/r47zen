# A script collect_host_pgo_profile.sh runs, not a package module.
# ruff: noqa: INP001
"""The steps of collect_host_pgo_profile.sh that read or time something.

slice-matrix SOURCE DEST LIMIT
    Copy SOURCE to DEST up to and including its LIMIT-th "Out:" line, the
    matrix training input. Fewer Out: lines than LIMIT is an error.

check-cflags -- DATABASE OPT_FLAG FLAGS
    Fail unless every compile in the compile_commands.json DATABASE carries
    OPT_FLAG and each of FLAGS, one shell-quoted string, so that the profile is
    taken from code built as the release builds it. The -- keeps a flag such as
    -O3 an operand.

timed-run --name NAME --log LOG --cwd DIR [--warn-degraded] -- COMMAND...
    Run COMMAND from DIR, its stdout and stderr into LOG, and print the seconds
    it took. A non-zero exit is the step's own, named NAME on stderr. With
    --warn-degraded, each LOG line that says "degraded" is repeated on stderr
    as a WARN: a fixture that failed or hit its timeout trained less than it
    should.

Exit status: 0 done; 1 an error; under timed-run, COMMAND's own status.
"""

from __future__ import annotations

import argparse
import json
import shlex
import subprocess
import sys
import time
from pathlib import Path


class StepError(Exception):
    """A failed step, with the exit status it reports."""

    def __init__(self, message: str, status: int = 1) -> None:
        """Keep the message and the exit status."""
        super().__init__(message)
        self.status = status


def slice_matrix(source: Path, dest: Path, limit: int) -> None:
    """Write source's lines up to its limit-th Out: line to dest."""
    out_count = 0
    kept = []
    for raw in source.read_text(encoding="utf-8", errors="replace").splitlines(
        keepends=True,
    ):
        kept.append(raw)
        if raw.lstrip().startswith("Out:"):
            out_count += 1
            if out_count == limit:
                break
    if out_count < limit:
        message = (
            f"matrix slice requested {limit} Out: cases but found only {out_count}"
        )
        raise StepError(message)
    dest.write_text("".join(kept), encoding="utf-8")


def _argv(entry: dict[str, object], database: Path) -> list[str]:
    """Return a compile_commands.json entry's argv."""
    arguments = entry.get("arguments")
    if isinstance(arguments, list):
        return [str(argument) for argument in arguments]
    command = entry.get("command")
    if not isinstance(command, str) or not command:
        message = (
            "Compile command entry missing both 'arguments' and 'command' "
            f"in {database}"
        )
        raise StepError(message)
    return shlex.split(command)


def check_cflags(database: Path, opt_flag: str, flags: str) -> None:
    """Raise StepError unless every compile carries opt_flag and each flag."""
    required = [opt_flag, *(flag for flag in shlex.split(flags) if flag)]
    commands = json.loads(database.read_text(encoding="utf-8"))
    if not commands:
        message = f"No compile commands found in {database}"
        raise StepError(message)
    for entry in commands:
        argv = _argv(entry, database)
        missing = [flag for flag in required if flag not in argv]
        if missing:
            message = (
                f"Effective clang flags missing {', '.join(missing)} for "
                f"{entry.get('file', '<unknown>')} in {database}"
            )
            raise StepError(message)


def timed_run(
    name: str,
    log: Path,
    cwd: Path,
    command: list[str],
    *,
    warn_degraded: bool,
) -> float:
    """Run command from cwd into log; return the seconds it took."""
    start = time.perf_counter()
    with log.open("wb") as log_file:
        # The collector's own instrumented binary or workload runner.
        status = subprocess.run(  # noqa: S603
            command,
            cwd=cwd,
            stdout=log_file,
            stderr=subprocess.STDOUT,
            check=False,
        ).returncode
    elapsed = time.perf_counter() - start
    if status != 0:
        message = f"{name} exited with {status}; see {log}"
        raise StepError(message, status)
    if warn_degraded:
        with log.open(encoding="utf-8", errors="replace") as log_file:
            for line in log_file:
                if "degraded" in line:
                    sys.stderr.write(f"WARN: {line.strip()}\n")
    return elapsed


def _parser() -> argparse.ArgumentParser:
    """Return the parser of the three steps."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    steps = parser.add_subparsers(dest="step", required=True)
    matrix = steps.add_parser("slice-matrix", help="stage the matrix input")
    matrix.add_argument("source", type=Path)
    matrix.add_argument("dest", type=Path)
    matrix.add_argument("limit", type=int)
    cflags = steps.add_parser("check-cflags", help="check the effective flags")
    cflags.add_argument("database", type=Path)
    cflags.add_argument("opt_flag")
    cflags.add_argument("flags")
    run = steps.add_parser("timed-run", help="run and time a training step")
    run.add_argument("--name", required=True, help="the step, as errors name it")
    run.add_argument("--log", required=True, type=Path)
    run.add_argument("--cwd", required=True, type=Path)
    run.add_argument("--warn-degraded", action="store_true")
    run.add_argument("command", nargs="+")
    return parser


def main(argv: list[str] | None = None) -> int:
    """Run the step the arguments name and return the exit status."""
    args = _parser().parse_args(argv)
    try:
        if args.step == "slice-matrix":
            slice_matrix(args.source, args.dest, args.limit)
        elif args.step == "check-cflags":
            check_cflags(args.database, args.opt_flag, args.flags)
        else:
            elapsed = timed_run(
                args.name,
                args.log,
                args.cwd,
                args.command,
                warn_degraded=args.warn_degraded,
            )
            sys.stdout.write(f"{elapsed:.6f}\n")
    except StepError as error:
        sys.stderr.write(f"{error}\n")
        return error.status
    return 0


if __name__ == "__main__":
    sys.exit(main())
