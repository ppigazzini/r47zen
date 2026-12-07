# A script run_native_clang_tidy.sh runs, not a package module.
# ruff: noqa: INP001
"""Read the native glue's compile databases for run_native_clang_tidy.sh.

A glue unit is a file under cpp/r47zen/. The checks that compile a seed take
the flags of the first glue unit of DATABASE, without its source, output, and
dependency file.

units DATABASE...
    Print "directory<TAB>file" for each glue unit, sorted by file: the
    directory of the first DATABASE that compiles it.

headers-alone DATABASE HEADER...
    Compile each HEADER alone, as the only content of an empty C file, and
    print "header: first error" for each that fails.

thread-safety DATABASE SOURCE
    Compile SOURCE with -Werror=thread-safety and exit with the compiler's
    status.
"""

from __future__ import annotations

import argparse
import json
import shlex
import subprocess
import sys
from pathlib import Path
from typing import Final

_GLUE: Final = "/cpp/r47zen/"
_WITH_VALUE: Final = {"-o", "-MT", "-MF"}


def units(databases: list[Path]) -> list[str]:
    """Return "directory<TAB>file" for each glue unit, first database first."""
    seen: dict[str, str] = {}
    for database in databases:
        for entry in json.loads(database.read_text(encoding="utf-8")):
            source = entry["file"]
            if _GLUE in source and source not in seen:
                seen[source] = str(database.parent)
    return [f"{directory}\t{source}" for source, directory in sorted(seen.items())]


def glue_compiler(database: Path) -> tuple[str, list[str], str]:
    """Return the first glue unit's compiler, its flags, and its directory."""
    unit = next(
        entry
        for entry in json.loads(database.read_text(encoding="utf-8"))
        if _GLUE in entry["file"]
    )
    args = shlex.split(unit["command"])
    flags: list[str] = []
    skip = False
    for arg in args[1:]:
        if skip:
            skip = False
        elif arg in _WITH_VALUE:
            skip = True
        elif arg not in {"-c", "-MD", unit["file"]}:
            flags.append(arg)
    return args[0], flags, unit["directory"]


def _compile(command: list[str], directory: str) -> subprocess.CompletedProcess[str]:
    """Run a compile from the database's own compiler and flags."""
    # The NDK's clang and the build's own flags, from its database.
    return subprocess.run(  # noqa: S603
        command,
        cwd=directory,
        capture_output=True,
        text=True,
        check=False,
    )


def headers_alone(database: Path, headers: list[str]) -> list[str]:
    """Return "header: first error" for each header that does not compile alone."""
    compiler, flags, directory = glue_compiler(database)
    failures = []
    for header in headers:
        done = _compile(
            [
                compiler,
                *flags,
                "-fsyntax-only",
                "-x",
                "c",
                "-include",
                header,
                "/dev/null",
            ],
            directory,
        )
        if done.returncode != 0:
            first = next(
                (line for line in done.stderr.splitlines() if "error:" in line),
                "",
            )
            failures.append(f"{header}: {first}")
    return failures


def thread_safety(database: Path, source: str) -> int:
    """Return the status of compiling source with -Werror=thread-safety."""
    compiler, flags, directory = glue_compiler(database)
    return _compile(
        [
            compiler,
            *flags,
            "-Wthread-safety",
            "-Werror=thread-safety",
            "-fsyntax-only",
            source,
        ],
        directory,
    ).returncode


def main(argv: list[str] | None = None) -> int:
    """Run the subcommand the arguments name."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    listed = commands.add_parser("units", help="list the glue units")
    listed.add_argument("databases", nargs="+", type=Path)
    alone = commands.add_parser("headers-alone", help="compile each header alone")
    alone.add_argument("database", type=Path)
    alone.add_argument("headers", nargs="+")
    guarded = commands.add_parser("thread-safety", help="compile a thread-safety seed")
    guarded.add_argument("database", type=Path)
    guarded.add_argument("source")
    args = parser.parse_args(argv)
    if args.command == "thread-safety":
        return thread_safety(args.database, args.source)
    lines = (
        units(args.databases)
        if args.command == "units"
        else headers_alone(
            args.database,
            args.headers,
        )
    )
    for line in lines:
        sys.stdout.write(f"{line}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
