"""Refuse a flag build_android.sh would not honor, before it resolves anything.

build_android.sh reads its arguments into one mode, full, android-only,
doctor, or pgo-profile-only, and the options beside it. A combination the
build would not honor fails at once with its own message: --doctor builds
nothing, so it stands alone; --android-only skips the native steps the
simulator tests and the PGO collection run in; --pgo-profile-only builds no
APK to verify. Each case here runs the script itself, and its message must be
all it prints, so nothing was resolved, detected, or built first; the order
of the flags does not matter.

An option without its value is refused too; an unknown argument prints the usage and
exits 1, and `--help` exits 0.
"""

from __future__ import annotations

import os
import subprocess
import unittest
from typing import Final

from r47_contracts._repo_paths import REPO_ROOT

SCRIPT: Final = REPO_ROOT / "scripts" / "android" / "build_android.sh"
DOCTOR: Final = "--doctor reports on the host and builds nothing; run it alone."
SIM: Final = (
    "--run-sim-tests requires the full Android build path. Run without --android-only."
)
PGO: Final = (
    "--collect-host-pgo and --pgo-profile-only require the full Android build"
    " path. Run without --android-only."
)
PACKAGING: Final = "--pgo-profile-only builds no APK, so it has no packaging to verify."

# Each case: the arguments, the environment it adds, and the one error line.
REFUSED: Final[list[tuple[list[str], dict[str, str], str]]] = [
    (["--doctor", "--android-only"], {}, DOCTOR),
    (["--android-only", "--doctor"], {}, DOCTOR),
    (["--doctor", "--verify-packaging"], {}, DOCTOR),
    (["--android-only", "--run-sim-tests"], {}, SIM),
    (["--run-sim-tests", "--android-only"], {}, SIM),
    (["--android-only", "--collect-host-pgo"], {}, PGO),
    (["--pgo-profile-only", "--android-only"], {}, PGO),
    (["--android-only", "--host-pgo-output-dir", "out"], {}, PGO),
    (["--pgo-profile-only", "--verify-packaging"], {}, PACKAGING),
    (["--verify-packaging-dir", "out", "--pgo-profile-only"], {}, PACKAGING),
    (["--pgo-profile-only"], {"R47_VERIFY_PACKAGING": "1"}, PACKAGING),
    (["--host-pgo-output-dir"], {}, "Missing value for --host-pgo-output-dir"),
]


def _run(argv: list[str], extra: dict[str, str]) -> subprocess.CompletedProcess[str]:
    """Run the script from the repository root with argv."""
    return subprocess.run(  # noqa: S603 - the repository's own build script
        ["bash", str(SCRIPT), *argv],  # noqa: S607 - bash from PATH, as a user runs it
        capture_output=True,
        text=True,
        cwd=REPO_ROOT,
        env={**os.environ, **extra},
        check=False,
        timeout=60,
    )


class BuildAndroidModesContractTest(unittest.TestCase):
    """Every refused combination fails first, alone, with its message."""

    def test_each_refused_combination_fails_before_anything_runs(self) -> None:
        """A refused combination prints its error and nothing else, and exits 1."""
        problems = []
        for argv, extra, message in REFUSED:
            done = _run(argv, extra)
            printed = (done.stdout + done.stderr).strip()
            if done.returncode != 1 or printed != f"ERROR: {message}":
                problems.append(f"{argv} {extra}: exit {done.returncode}, {printed!r}")
        if problems:
            raise AssertionError("\n".join(problems))

    def test_an_unknown_argument_fails_with_the_usage(self) -> None:
        """An unknown argument is named, the usage follows, and it exits 1."""
        done = _run(["--bogus"], {})
        lines = [*done.stderr.splitlines(), "", ""]
        if (
            done.returncode != 1
            or done.stdout
            or lines[0] != "Unknown argument: --bogus"
            or not lines[1].startswith("Usage: ")
        ):
            message = f"--bogus: exit {done.returncode}, {done.stdout!r}, {lines[:2]}"
            raise AssertionError(message)

    def test_help_prints_the_usage_and_succeeds(self) -> None:
        """--help prints the usage alone and exits 0, whatever follows it."""
        done = _run(["--help", "--android-only", "--doctor"], {})
        if done.returncode != 0 or not done.stdout.startswith("Usage: ") or done.stderr:
            message = f"--help: exit {done.returncode}, {done.stdout[:80]!r}"
            raise AssertionError(message)


if __name__ == "__main__":
    unittest.main()
