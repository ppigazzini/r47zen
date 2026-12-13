"""Run the build doctor against a stub SDK, each requirement seeded away.

build_doctor.py is what `build_android.sh --doctor` runs. Here it runs the same
way, as a script with the facts the build resolves, against a stub tree: an SDK
with the pinned platform, build tools, and CMake; stub tools alone on PATH; and
a stub JDK whose major version, 99, no real installation has, so a host JDK
cannot stand in for it. The full tree passes with every row; then each seed
takes one requirement away and must fail its row, or, for what a full build
provides, change the row and still pass.

Each seed must change exactly its rows and the exit status: a failed row for what the
build cannot provide, such as another platform minor, a `cmake` of another version on
`PATH`, or an app-module copy of the core back; a changed row and exit 0 for a
non-pinned NDK and for what a full build provides, such as xlsxio in its prefix, a
missing font, a lock upstream moved past, or stale staged inputs.
"""

from __future__ import annotations

import subprocess
import sys
import tempfile
import unittest
from dataclasses import dataclass
from pathlib import Path
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import REPO_ROOT

if TYPE_CHECKING:
    from collections.abc import Callable

DOCTOR: Final = REPO_ROOT / "scripts" / "android" / "build_doctor.py"
CORE: Final = "https://example.invalid/core.git"
HEAD: Final = "1" * 40
OTHER: Final = "2" * 40
INSTALLS: Final = (
    "on Debian or Ubuntu, bash scripts/android/install_linux_build_deps.sh"
)


def _stub(path: Path, body: str) -> None:
    """Write an executable shell stub."""
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(f"#!/bin/sh\n{body}\n", encoding="utf-8")
    path.chmod(0o755)


class Stub:
    """A host and a tree on which every requirement is met."""

    def __init__(self, base: Path) -> None:
        """Lay the tree out under base."""
        self.base = base
        self.root, self.sdk, self.bin = base / "root", base / "sdk", base / "bin"
        (self.root / "res" / "fonts").mkdir(parents=True)
        for font in ("A.ttf", "B.xlsx"):
            (self.root / "res" / "fonts" / font).write_text("", encoding="utf-8")
        (self.root / "upstream.source").write_text(
            f"upstream_url={CORE}\nupstream_ref=main\n",
            encoding="utf-8",
        )
        (self.sdk / "platforms" / "android-37.2").mkdir(parents=True)
        (self.sdk / "build-tools" / "37.0.0").mkdir(parents=True)
        _stub(self.sdk / "cmake" / "4.1.2" / "bin" / "cmake", "exit 0")
        for tool in ("meson", "ninja", "python3", "m4"):
            _stub(self.bin / tool, "exit 0")
        _stub(self.bin / "pkg-config", "exit 0")
        _stub(self.base / "jdk" / "bin" / "java", self.java("99.0.1"))
        self.args = {
            "--root": str(self.root),
            "--defaults": "android/r47-defaults.properties",
            "--jdk": "99",
            "--sdk-root": str(self.sdk),
            "--compile-sdk": "37",
            "--compile-sdk-minor": "2",
            "--build-tools": "37.0.0",
            "--ndk": "30.0.1",
            "--ndk-pin": "30.0.1",
            "--cmake": "4.1.2",
            "--xlsxio-url": "https://example.invalid/xlsxio.git",
            "--xlsxio-commit": "abc",
            "--xlsxio-prefix": str(self.base / "xlsxio"),
            "--staged-inputs": str(self.base / "staged" / "STAGED-INPUTS.properties"),
        }
        self.fonts = ["A.ttf", "B.xlsx"]
        self.absent = [str(self.root / "cpp" / "c47"), str(self.root / "cpp" / "gmp")]

    @staticmethod
    def java(version: str) -> str:
        """Return a java stub that reports version, as -XshowSettings does."""
        return f"echo '    java.specification.version = {version}' >&2"

    def lock(self, commit: str, listed: str | None) -> None:
        """Pin commit in upstream.lock; git ls-remote lists listed, or fails."""
        (self.root / "upstream.lock").write_text(
            f"upstream_commit={commit}\n",
            encoding="utf-8",
        )
        reply = f"printf '%s\\trefs/heads/main\\n' {listed}" if listed else "exit 128"
        _stub(
            self.bin / "git",
            f'[ "$*" = "ls-remote {CORE} main" ] || exit 2\n{reply}',
        )

    def stage(self, recorded: str, current: str | None) -> None:
        """Record a staged fingerprint; the compute script finds current, or fails."""
        staged = Path(self.args["--staged-inputs"])
        staged.parent.mkdir(parents=True)
        staged.write_text(
            f"R47_STAGED_CORE_VERSION=3a53f7e1\n"
            f"R47_STAGED_INPUTS_COMBINED_FINGERPRINT={recorded}\n",
            encoding="utf-8",
        )
        body = (
            f'printf "R47_STAGED_INPUTS_COMBINED_FINGERPRINT={current}\\n" >"$2"'
            if current
            else "exit 1"
        )
        _stub(
            self.root / "scripts" / "android" / "compute_staged_native_inputs.sh",
            body,
        )
        (self.bin / "bash").symlink_to("/bin/bash")

    def run(self) -> tuple[int, dict[str, str]]:
        """Run the doctor; return its exit status and its rows by name."""
        argv = [sys.executable, "-I", str(DOCTOR)]
        for option, value in self.args.items():
            argv += [option, value]
        for font in self.fonts:
            argv += ["--font", font]
        for path in self.absent:
            argv += ["--absent", path]
        env = {"PATH": str(self.bin), "HOME": str(self.base / "home")}
        env["JAVA_HOME"] = str(self.base / "jdk")
        done = subprocess.run(  # noqa: S603 - the doctor under test, on a stub
            argv,
            capture_output=True,
            text=True,
            env=env,
            check=False,
            timeout=120,
        )
        lines = done.stdout.splitlines()
        if lines[:2] != ["R47 Android Doctor", "=================="]:
            message = f"the doctor printed no report: {done.stdout}{done.stderr}"
            raise AssertionError(message)
        rows = {line[:22].rstrip(): line[23:] for line in lines[2:]}
        return done.returncode, rows


@dataclass(frozen=True)
class Seed:
    """One requirement taken away: every row it changes, and the exit status."""

    apply: Callable[[Stub], object]
    rows: dict[str, str]
    status: int


def _cmake_on_path(stub: Stub, version: str) -> None:
    (stub.sdk / "cmake" / "4.1.2" / "bin" / "cmake").unlink()
    _stub(stub.bin / "cmake", f"echo 'cmake version {version}'")


def _copy_back(stub: Stub) -> None:
    for path in stub.absent:
        Path(path).mkdir(parents=True)


# The row texts may name {base}, {bin}, {root}, or {sdk}, the stub's folders.
SEEDS: Final[dict[str, Seed]] = {
    "a JDK of another major": Seed(
        lambda s: _stub(s.base / "jdk" / "bin" / "java", Stub.java("98")),
        {"build jdk": "99 missing (no installed JDK matches the toolchain pin)"},
        1,
    ),
    "only another minor of the platform": Seed(
        lambda s: (s.sdk / "platforms" / "android-37.2").rename(
            s.sdk / "platforms" / "android-37",
        ),
        {"compile sdk": "android-37.2 missing"},
        1,
    ),
    "no build tools": Seed(
        lambda s: (s.sdk / "build-tools" / "37.0.0").rmdir(),
        {"build tools": "37.0.0 missing"},
        1,
    ),
    "no NDK resolved": Seed(
        lambda s: s.args.update({"--ndk": ""}),
        {"ndk": "missing (wanted 30.0.1 under {sdk}/ndk)"},
        1,
    ),
    "an NDK other than the pin": Seed(
        lambda s: s.args.update({"--ndk": "29.0.9"}),
        {
            "ndk": "29.0.9 present; WARNING: not the pinned 30.0.1 that CI and"
            " releases build with",
        },
        0,
    ),
    "the pinned CMake only on PATH": Seed(
        lambda s: _cmake_on_path(s, "4.1.2"),
        {"cmake": "4.1.2 present ({bin}/cmake)"},
        0,
    ),
    "another CMake on PATH": Seed(
        lambda s: _cmake_on_path(s, "4.2.3"),
        {"cmake": "missing: the build wants 4.1.2; the cmake on PATH is 4.2.3"},
        1,
    ),
    "no meson": Seed(
        lambda s: (s.bin / "meson").unlink(),
        {"meson": f"missing; {INSTALLS} installs it"},
        1,
    ),
    "no gmp": Seed(
        lambda s: _stub(s.bin / "pkg-config", '[ "$2" != gmp ]'),
        {"host libraries": f"missing: gmp; {INSTALLS} installs them"},
        1,
    ),
    "no minizip to build xlsxio with": Seed(
        lambda s: _stub(s.bin / "pkg-config", '[ "$2" != minizip ]'),
        {
            "xlsxio": "not built yet, and a full build needs minizip to build it;"
            f" {INSTALLS} installs it",
        },
        1,
    ),
    "xlsxio in the build's prefix": Seed(
        lambda s: _stub(s.base / "xlsxio" / "bin" / "xlsxio_xlsx2csv", "exit 0"),
        {"xlsxio": "cached at {base}/xlsxio/bin/xlsxio_xlsx2csv"},
        0,
    ),
    "a font missing": Seed(
        lambda s: (s.root / "res" / "fonts" / "B.xlsx").unlink(),
        {
            "font source": "not hydrated yet; a full build syncs {root}/res/fonts"
            " from upstream",
        },
        0,
    ),
    "a lock upstream moved past": Seed(
        lambda s: s.lock(HEAD, OTHER),
        {
            "upstream lock": f"{HEAD} ({CORE})",
            "upstream head": f"{OTHER}; WARNING: the lock pins another commit, so"
            " local checks verify a different core than CI",
        },
        0,
    ),
    "a current lock": Seed(
        lambda s: s.lock(HEAD, HEAD),
        {
            "upstream lock": f"{HEAD} ({CORE})",
            "upstream head": f"{HEAD} (the lock is current)",
        },
        0,
    ),
    "an unreachable upstream": Seed(
        lambda s: s.lock(HEAD, None),
        {
            "upstream lock": f"{HEAD} ({CORE})",
            "upstream head": "unreachable; cannot tell whether the lock trails it",
        },
        0,
    ),
    "current staged inputs": Seed(
        lambda s: s.stage("f1", "f1"),
        {"staged inputs": "current (core 3a53f7e1)"},
        0,
    ),
    "stale staged inputs": Seed(
        lambda s: s.stage("f1", "f2"),
        {"staged inputs": "stale (last core 3a53f7e1); a full build re-stages them"},
        0,
    ),
    "inputs it cannot fingerprint": Seed(
        lambda s: s.stage("f1", None),
        {
            "staged inputs": "cannot verify against the canonical inputs; a full"
            " build re-stages them",
        },
        0,
    ),
    "two app-module copies back": Seed(
        _copy_back,
        {"app-module core copies": "present ({root}/cpp/c47, {root}/cpp/gmp)"},
        1,
    ),
}


class BuildDoctorContractTest(unittest.TestCase):
    """The doctor reports every row and fails only on what the build lacks."""

    def test_a_host_with_every_requirement_passes(self) -> None:
        """The full stub passes, every row present and none failed."""
        with tempfile.TemporaryDirectory() as scratch:
            stub = Stub(Path(scratch))
            status, rows = stub.run()
            expected = {
                "defaults": "android/r47-defaults.properties",
                "build jdk": f"99 present ({stub.base}/jdk)",
                "sdk root": str(stub.sdk),
                "compile sdk": "android-37.2 present",
                "build tools": "37.0.0 present",
                "ndk": "30.0.1 present",
                "cmake": f"4.1.2 present ({stub.sdk}/cmake/4.1.2)",
                "meson": f"present ({stub.bin}/meson)",
                "ninja": f"present ({stub.bin}/ninja)",
                "python3": f"present ({stub.bin}/python3)",
                "pkg-config": f"present ({stub.bin}/pkg-config)",
                "m4": f"present ({stub.bin}/m4)",
                "host libraries": "gtk+-3.0, freetype2, and gmp present",
                "xlsxio": "not built yet; a full build builds abc from"
                " https://example.invalid/xlsxio.git",
                "font source": f"canonical root at {stub.root}/res/fonts",
                "upstream lock": f"absent; will follow latest from {CORE}",
                "staged inputs": "not staged yet; a full build stages"
                f" {stub.base}/staged/STAGED-INPUTS.properties",
                "app-module core copies": "absent",
            }
        if (status, rows) != (0, expected):
            message = f"the full stub read wrong: exit {status}, {rows}"
            raise AssertionError(message)

    def test_each_seed_changes_its_row_and_only_it(self) -> None:
        """Each requirement taken away changes its own row and the exit status."""
        problems = []
        for name, seed in SEEDS.items():
            with tempfile.TemporaryDirectory() as scratch:
                stub = Stub(Path(scratch))
                _, before = stub.run()
                seed.apply(stub)
                status, after = stub.run()
                folders = {"base": stub.base, "bin": stub.bin, "root": stub.root}
                want = {
                    row: text.format(sdk=stub.sdk, **folders)
                    for row, text in seed.rows.items()
                }
            changed = {
                row: text for row, text in after.items() if before.get(row) != text
            }
            if (status, changed) != (seed.status, want):
                problems.append(f"{name}: exit {status}, changed {changed}")
        if problems:
            raise AssertionError("\n".join(problems))


if __name__ == "__main__":
    unittest.main()
