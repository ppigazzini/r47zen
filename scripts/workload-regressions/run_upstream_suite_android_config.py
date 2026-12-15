# A script run_upstream_suite_android_config.sh runs, not a package module.
# ruff: noqa: INP001
"""Run upstream's own test suite as the app builds the core.

The suite is built with the GMP the release links, CALCMODEL=USER_R47, and the
compiler and flags of the release library, read from its compile_commands.json:
the NDK's clang, -O3, ThinLTO, the PGO profile when the build used one,
_FORTIFY_SOURCE, NDEBUG, stack protection, and the firmware's -fsigned-char
-fno-strict-aliasing. The release's CMakeCache.txt names its GMP, R47_GMP_PREFIX,
whose r47-gmp.stamp holds the flags it was built with. Upstream's own build of
its suite uses the system's GMP, C47, and -O0, so a result that is right only
under the app's flags passes it. "Upstream Suite On The App's
Configuration" in android/docs/dev/tests-and-contracts.md lists what it catches
and what it cannot.

It runs after a release build of the app (build_android.sh in CI, which leaves
build.sim configured). It reads the release's database (--app-db, or the newest
arm64 RelWithDebInfo one under android/app/.cxx), has ninja build only the
generated inputs of the suite's units and the test programs, compiles those units,
and links an x86_64 executable: the NDK's clang builds for the host, so the
release's target, sysroot, -m flags, include paths, and defines other than
_FORTIFY_SOURCE and NDEBUG are left out, from the core's flags and from the
flags scripts/android/build_gmp.sh builds the host's GMP with, -fno-math-errno
is added when the release's target implies it, and the run first checks that
the effective _FORTIFY_SOURCE, NDEBUG, math errno, char signedness, and whether
it optimizes match the release's. Upstream's tools/runTestSuite.py runs the suite,
each test file in its own process, as upstream runs it. The run fails unless the
runner ends normally, with its summary, after every case the test files hold, with
no case failed, and with every process ended well, so with no GMP memory held.

--target app builds the suite for the release's own target instead, so that the
code under test is the arm64 code the app ships, which no other CI step runs: the
release's target, sysroot, and -m flags are kept, the glue's GTK stand-ins
(stubs/, android_mocks.h with HOST_TOOL_BUILD) and its clocks (glib_clock.c) take
GTK's place, and the suite links the release's own libgmp.a and links static
against bionic. It runs nothing: it packs
the suite and the files it reads, paths relative to the project root, into
android/build/upstream-suite-app-target/upstream-suite-app-target.tar.
--run <suite> runs a suite built elsewhere from the project root, where that tar
unpacks, and checks it as above. android-ci builds the tar on x86-64 and runs it
on an arm64 runner.

--log <log> --status <exit status> checks a saved log and builds nothing.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import os
import re
import shlex
import shutil
import subprocess
import sys
import tarfile
from pathlib import Path
from typing import Final

# What a run reads from the project root, besides the test files' directory:
# upstream's runner, res/testPgms/testPgms.bin, which the runner copies to where
# the suite's HAL reads it, and src/c47/items.h, which the suite reads to resolve
# ITM_ names.
_RUNNER: Final = "tools/runTestSuite.py"
READ_AT_RUN: Final = (
    _RUNNER,
    "res/testPgms/testPgms.bin",
    "src/testSuite/tests",
    "src/c47/items.h",
)

_COMPARED_MACROS: Final = (
    "_FORTIFY_SOURCE",
    "NDEBUG",
    "__NO_MATH_ERRNO__",
    "__CHAR_UNSIGNED__",
    "__OPTIMIZE__",
)
_TARGET_FLAG: Final = r"--target=.*|--sysroot=.*|-m.*|-no-canonical-prefixes"
_NOT_BUILT: Final = (
    r"-fuse-ld=.*|-fsanitize.*|-fprofile-(generate|instr-generate|update).*|-W(?!p,).*"
)
_KEPT_MACRO: Final = re.compile(r"(-D|-U|-Wp,-D|-Wp,-U)(_FORTIFY_SOURCE|NDEBUG)\b")

type Case = tuple[str, str, str, tuple[str, ...]]
type Job = tuple[str, list[str]]


class SuiteError(Exception):
    """A failure the run reports as FAIL, with exit status 1."""


def _say(text: str) -> None:
    """Print a line and flush, so it lands in order with the tools' output."""
    sys.stdout.write(f"{text}\n")
    sys.stdout.flush()


def _run(
    command: list[str],
    cwd: Path | str | None = None,
) -> subprocess.CompletedProcess[str]:
    """Run a command the script assembled, capturing its output as text."""
    # The commands are the build's own compilers and tools, from its databases.
    return subprocess.run(  # noqa: S603
        command,
        cwd=cwd,
        capture_output=True,
        text=True,
        check=False,
    )


def expected_cases(root: Path) -> int:
    """Return the cases the listed test files hold: one for each OUT line.

    A listed file that does not exist holds none; the runner names its entry.
    """
    tests = root / "src/testSuite/tests"
    listed = (tests / "testSuiteList.txt").read_text().splitlines()
    names = [line.split(";")[0].strip() for line in listed]
    files = [tests / f"{name}.txt" for name in names if name]
    return sum(
        line.split(";")[0].strip().lower().startswith("out:")
        for file in files
        if file.is_file()
        for line in file.read_text(errors="replace").splitlines()
    )


def failed_cases(text: str) -> dict[tuple[str, int], Case]:
    """Return each failed case of a suite log, by file and line.

    abortTest prints a record for each wrong value of a case, each ending in the
    case's input and current lines, its file and line, and a dashed line. A
    record's mismatch lines are what it printed since the dashed line or file
    header before it.
    """
    cases: dict[tuple[str, int], Case] = {}
    for raw in re.split(r"\n-{20,}\n", text):
        block = raw.split("Performing tests from file")[-1]
        record = re.search(
            r"(?:^|\n)([^\n]*)\n([^\n]*)\nin file (\S+) line (\d+)\s*$",
            block,
        )
        if record:
            mismatches = {
                line.strip()
                for line in block.splitlines()
                if " should be " in line or line.startswith("but it is ")
            }
            where = (record[3], int(record[4]))
            name, _, _, old = cases.get(where, (record[3], "", "", ()))
            cases[where] = (
                name,
                record[1],
                record[2],
                tuple(sorted(mismatches | set(old))),
            )
    return cases


def check(root: Path, text: str, status: int, log: Path | str) -> None:
    """Check the runner's log and its exit status, or raise SuiteError."""
    # The runner returns 1 when the process of a test file did not end with 0, and
    # names that file; testSuite returns 1 for a failed case or GMP memory left
    # over. Any other status, or no combined summary, is a runner that stopped.
    summary = re.search(
        r"NUMBER OF TESTS +(\d+).*?(\d+) TESTS? +PASSED.*?(\d+) TESTS? +FAILED",
        text,
        re.DOTALL,
    )
    if status not in {0, 1} or not summary:
        found = "found" if summary else "missing"
        message = (
            f"the runner stopped early (status {status}, summary {found}); see {log}"
        )
        raise SuiteError(message)
    total, passed, failed = map(int, summary.groups())
    _say(f"{total} cases, {passed} passed, {failed} failed")
    ended_badly = re.findall(
        r"^\S+: (?:exit code|stopped by signal|no result within) .*$",
        text,
        re.MULTILINE,
    )
    for entry in ended_badly:
        _say(f"ended badly: {entry}")
    expected = expected_cases(root)
    if total != expected or passed + failed != total:
        message = (
            f"the suite ran {total} cases, and its test files hold {expected}; "
            f"see {log}"
        )
        raise SuiteError(message)

    cases = failed_cases(text)
    for name, line in sorted(cases):
        _, case_in, case_out, mismatches = cases[name, line]
        _say(
            f"failure: {name} line {line}: {case_in} {case_out} "
            f"{' / '.join(mismatches)}",
        )
    if len(cases) != failed:
        message = (
            f"the suite counted {failed} failed cases and printed {len(cases)}; "
            f"see {log}"
        )
        raise SuiteError(message)
    if not cases and (status or ended_badly):
        message = (
            "a test file's process ended badly with no failed case, as one that "
            f"leaves GMP memory over does; see {log}"
        )
        raise SuiteError(message)
    if cases:
        message = (
            f"{len(cases)} upstream cases fail on the app's configuration; see {log}"
        )
        raise SuiteError(message)
    _say("OK: upstream's suite on the app's configuration: every case passes.")


def run_and_check(root: Path, suite: Path) -> None:
    """Run a built suite through upstream's runner and check its log."""
    # Each test file gets its own process, from the state fnReset() sets, as
    # upstream records its expected values: in one process a file starts from the
    # settings the file before it left. With TESTSUITE_PROCESSES=1 the runner uses
    # one process, so it gets at least 2. It limits the time each file gets.
    runner = root / _RUNNER
    if not runner.is_file():
        message = f"no {runner}: sync an upstream core that has its suite runner."
        raise SuiteError(message)
    log = suite.parent / "testSuite.log"
    with log.open("w") as out:
        # The suite this run built, or the one --run names.
        status = subprocess.run(  # noqa: S603
            [
                sys.executable,
                "-I",
                str(runner),
                str(suite),
                str(root / "src/testSuite/tests/testSuiteList.txt"),
            ],
            cwd=root,
            env={**os.environ, "TESTSUITE_PROCESSES": str(max(2, os.cpu_count() or 1))},
            stdout=out,
            stderr=subprocess.STDOUT,
            check=False,
        ).returncode
    check(root, log.read_text(errors="replace"), status, log)


def macros(directory: Path | str, command: list[str]) -> dict[str, str | None]:
    """Return the macros that decide what the code means, as a compile sees them."""
    probe = [
        t for t in command if t not in {"-c", "-w"} and not t.endswith((".c", ".o"))
    ]
    probe = [
        t for i, t in enumerate(probe) if t != "-o" and (i == 0 or probe[i - 1] != "-o")
    ]
    result = _run([*probe, "-dM", "-E", "-x", "c", "/dev/null"], cwd=directory)
    if result.returncode != 0:
        sys.stderr.write(f"{result.stderr}\n")
        message = f"the compiler could not print its macros: {shlex.join(probe)}"
        raise SuiteError(message)
    found = dict(re.findall(r"#define (\S+) ?(.*)", result.stdout))
    return {name: found.get(name) for name in _COMPARED_MACROS}


def release_flags(
    release: dict[str, str],
    release_argv: list[str],
    *,
    for_app: bool,
) -> tuple[list[str], list[str]]:
    """Return the app's flags the suite takes, and the release's macro probe.

    The release's compile of decNumber.c, every flag kept in order but those that
    name the app's tree: its include paths, forced include, defines, and output;
    for the host, the flags that name the target go too.
    """
    left_out = re.compile(_NOT_BUILT if for_app else f"{_TARGET_FLAG}|{_NOT_BUILT}")
    app_flags: list[str] = []
    release_probe = [release_argv[0]]
    tokens = iter(release_argv[1:])
    for token in tokens:
        if token in {"-o", "-include", "-isystem", "-I", "-MF", "-MT", "-MQ"}:
            value = next(tokens)
            if token in {"-include", "-isystem", "-I"}:
                release_probe += [token, value]
        elif token in {"-c", release["file"]}:
            pass
        elif token.startswith(("-I", "-D", "-U", "-Wp,-D", "-Wp,-U")):
            release_probe.append(token)
            if _KEPT_MACRO.match(token):
                app_flags.append(token)
        else:
            release_probe.append(token)
            if not left_out.fullmatch(token):
                app_flags.append(token)
    return app_flags, release_probe


def suite_jobs(  # noqa: PLR0913 - the build's whole plan, passed once
    root: Path,
    units: list[dict[str, str]],
    cc: str,
    app_flags: list[str],
    launcher: list[str],
    *,
    gmp: Path,
    for_app: bool,
) -> list[Job]:
    """Return each compile of the suite, rewritten for the app.

    The GMP the suite links ahead of the system's, R47, and the release's flags
    last, so they win over the suite's. For the app's target, the host's include
    paths, machine flags, PulseAudio, and -pthread go too, and the glue's GTK
    stand-ins come first.
    """
    glue = root / "android/app/src/main/cpp/r47zen"
    objects = _build_dir(root, for_app=for_app) / "objects"
    dropped = re.compile(
        r"-(MD|c|O.*|g.*|W.*|fdiagnostics-color.*|fsanitize.*|DCALCMODEL=.*)"
        + (r"|-(I/usr/.*|m.*|DWITH_PULSEAUDIO|pthread)" if for_app else ""),
    )
    stand_ins = [f"-I{glue}/stubs", f"-I{glue}", "-DHOST_TOOL_BUILD"] if for_app else []
    jobs: list[Job] = []
    for index, unit in enumerate(units):
        # Every word before the first flag is the compiler, after a launcher meson
        # may put first: "ccache cc" on a runner, "cc" here.
        argv = shlex.split(unit["command"])
        while argv and not argv[0].startswith("-"):
            argv.pop(0)
        kept: list[str] = []
        tokens = iter(argv)
        for token in tokens:
            if token in {"-MQ", "-MF", "-o"}:
                next(tokens)
            elif token != unit["file"] and not dropped.fullmatch(token):
                kept.append(token)
        jobs.append(
            (
                unit["directory"],
                [
                    *launcher,
                    cc,
                    *stand_ins,
                    f"-I{gmp / 'include'}",
                    *kept,
                    *app_flags,
                    "-DCALCMODEL=USER_R47",
                    "-w",
                    "-c",
                    unit["file"],
                    "-o",
                    str(objects / f"{index:03d}.o"),
                ],
            ),
        )
    if for_app:  # every glue unit gets android_mocks.h through -include, as in the app
        jobs.append(
            (
                str(root),
                [
                    *launcher,
                    cc,
                    *app_flags,
                    *stand_ins,
                    f"-I{gmp / 'include'}",
                    "-include",
                    str(glue / "android_mocks.h"),
                    "-w",
                    "-c",
                    str(glue / "glib_clock.c"),
                    "-o",
                    str(objects / "glib_clock.o"),
                ],
            ),
        )
    return jobs


def build_generated_inputs(
    root: Path,
    sim_dir: Path,
    units: list[dict[str, str]],
) -> None:
    """Build the generated files the units read and the test programs, in build.sim.

    They are staged where the suite reads them, as build_sim_assets.sh --run-tests
    does.
    """
    query = subprocess.run(  # noqa: S603
        ["ninja", "-C", str(sim_dir), "-t", "query", *(u["output"] for u in units)],  # noqa: S607
        capture_output=True,
        text=True,
        check=True,
    ).stdout
    generated: set[str] = set()
    inputs = False
    for line in query.splitlines():
        entry = line.strip()
        if entry == "outputs:" or not line.startswith(" "):
            inputs = False
        elif entry.startswith("input:"):
            inputs = True
        elif inputs:
            path = entry.removeprefix("|| ").removeprefix("| ")
            if not path.startswith(("../", "/")):
                generated.add(path)
    subprocess.run(  # noqa: S603
        ["ninja", "-C", str(sim_dir), "testPgms", *sorted(generated)],  # noqa: S607
        check=True,
    )
    (root / "res/testPgms").mkdir(parents=True, exist_ok=True)
    shutil.copy(sim_dir / "src/generateTestPgms/testPgms.bin", root / "res/testPgms/")


def compile_all(build_dir: Path, jobs: list[Job]) -> list[str]:
    """Compile every job in parallel into a fresh directory; return the objects."""
    shutil.rmtree(build_dir, ignore_errors=True)
    (build_dir / "objects").mkdir(parents=True)
    with concurrent.futures.ThreadPoolExecutor(os.cpu_count()) as pool:
        for result in pool.map(lambda job: _run(job[1], cwd=job[0]), jobs):
            if result.returncode != 0:
                sys.stderr.write(f"{result.stderr}\n")
                message = f"a compile failed: {shlex.join(result.args)}"
                raise SuiteError(message)
    return sorted(map(str, (build_dir / "objects").glob("*.o")))


def release_gmp(app_db: str) -> Path:
    """Return the GMP the release linked, which its CMakeCache.txt names."""
    cache = Path(app_db).with_name("CMakeCache.txt")
    lines = cache.read_text().splitlines() if cache.is_file() else []
    for line in lines:
        if line.startswith("R47_GMP_PREFIX:"):
            gmp = Path(line.partition("=")[2])
            if (gmp / "lib/libgmp.a").is_file() and (gmp / "r47-gmp.stamp").is_file():
                return gmp
    message = f"{cache} names no GMP that is built: build the release first."
    raise SuiteError(message)


def host_gmp(root: Path, cc: str, release: Path) -> Path:
    """Build GMP for the host as the release's was built, its target flags left out.

    The flags the release's r47-gmp.stamp records, less the target, warnings, and
    defines but _FORTIFY_SOURCE and NDEBUG, as for the core. build_gmp.sh appends
    -std=gnu17 itself, and reuses a build of the same inputs.
    """
    stamp = (release / "r47-gmp.stamp").read_text().splitlines()
    cflags = next((line[7:] for line in stamp if line.startswith("cflags=")), None)
    if cflags is None:
        message = f"{release}/r47-gmp.stamp has no cflags line."
        raise SuiteError(message)
    left_out = re.compile(f"{_TARGET_FLAG}|{_NOT_BUILT}|-std=gnu17")
    flags = [
        token
        for token in shlex.split(cflags)
        if not left_out.fullmatch(token)
        and (not token.startswith(("-D", "-U")) or _KEPT_MACRO.match(token))
    ]
    ldflags = ["-fuse-ld=lld"] if any(t.startswith("-flto") for t in flags) else []
    result = _run(
        [
            "bash",
            str(root / "scripts/android/build_gmp.sh"),
            "--cc",
            cc,
            "--cflags",
            shlex.join(flags),
            "--ldflags",
            shlex.join(ldflags),
            "--out-root",
            str(Path.home() / ".cache/r47/gmp/build"),
            "--jobs",
            str(os.cpu_count() or 1),
        ],
    )
    if result.returncode != 0:
        sys.stderr.write(result.stderr)
        message = "building GMP for the host failed."
        raise SuiteError(message)
    return Path(result.stdout.strip().splitlines()[-1])


def suite_gmp(root: Path, app_db: str, cc: str, *, for_app: bool) -> Path:
    """Return the GMP the suite links: the release's, or the host's built like it."""
    gmp = release_gmp(app_db)
    return gmp if for_app else host_gmp(root, cc, gmp)


def _build_dir(root: Path, *, for_app: bool) -> Path:
    """Return where the build of the suite goes."""
    name = "upstream-suite-app-target" if for_app else "upstream-suite-android-config"
    return root / "android/build" / name


def _release_command(app_db: str) -> tuple[dict[str, str], list[str]]:
    """Return the release's compile of decNumber.c and its argv, launcher dropped."""
    release = next(
        c
        for c in json.loads(Path(app_db).read_text())
        if c["file"].endswith("/decNumberICU/decNumber.c")
    )
    argv = (
        shlex.split(release["command"])
        if "command" in release
        else release["arguments"]
    )
    if Path(argv[0]).name in {"ccache", "sccache"}:
        argv = argv[1:]
    return release, argv


def build_and_run(root: Path, app_db: str, *, for_app: bool) -> None:
    """Build the suite with the release's flags, then run it or pack it."""
    sim_dir = root / "build.sim"
    build_dir = _build_dir(root, for_app=for_app)
    if not app_db:
        found = (root / "android/app/.cxx/RelWithDebInfo").glob(
            "*/arm64-v8a/compile_commands.json",
        )
        app_db = str(max(found, key=os.path.getmtime, default=""))
    for needed, hint in (
        (app_db, "build the release first"),
        (str(sim_dir / "compile_commands.json"), "build the simulator first"),
    ):
        if not needed or not Path(needed).is_file():
            message = f"no {needed or 'release compile_commands.json'}: {hint}."
            raise SuiteError(message)

    release, release_argv = _release_command(app_db)
    cc = release_argv[0]
    gmp = suite_gmp(root, app_db, cc, for_app=for_app)
    app_flags, release_probe = release_flags(release, release_argv, for_app=for_app)
    release_macros = macros(release["directory"], release_probe)
    if release_macros["__NO_MATH_ERRNO__"] and not for_app:
        app_flags.append(
            "-fno-math-errno",
        )  # Android's target default; the host's is math errno
    link_flags = [
        t
        for t in app_flags
        if t.startswith(("-flto", "-fprofile-use", "--target=", "--sysroot="))
    ]
    if any(t.startswith("-flto") for t in link_flags):
        link_flags.append("-fuse-ld=lld")
    launcher = ["ccache"] if shutil.which("ccache") else []
    _say(
        f"database: {app_db}\ncompiler: {cc}\napp flags: {shlex.join(app_flags)}\n"
        f"link flags: {shlex.join(link_flags)}\nGMP: {gmp}",
    )

    units = [
        c
        for c in json.loads((sim_dir / "compile_commands.json").read_text())
        if "src/testSuite/testSuite.p/" in c["output"]
    ]
    if not units:
        message = "no suite units in build.sim/compile_commands.json."
        raise SuiteError(message)
    jobs = suite_jobs(root, units, cc, app_flags, launcher, gmp=gmp, for_app=for_app)
    # The lane must not test a configuration the release does not build.
    lane_macros = macros(jobs[0][0], [t for t in jobs[0][1] if t not in launcher])
    if release_macros != lane_macros:
        message = (
            f"the lane would build {lane_macros}, the release builds {release_macros}."
        )
        raise SuiteError(message)
    _say(f"macros as the release: {release_macros}")

    build_generated_inputs(root, sim_dir, units)
    objects = compile_all(build_dir, jobs)
    suite = build_dir / "testSuite"
    if for_app:
        # Static, so the suite runs on an arm64 Linux with no Android userland. Its
        # libc and libm are the NDK's static bionic, then, not a device's libc.so
        # and libm.so.
        subprocess.run(  # noqa: S603
            [
                cc,
                *objects,
                str(gmp / "lib/libgmp.a"),
                *link_flags,
                "-static",
                "-lm",
                "-o",
                str(suite),
            ],
            check=True,
        )
        bundle = build_dir / "upstream-suite-app-target.tar"
        with tarfile.open(bundle, "w") as tar:
            for path in (suite, *(root / path for path in READ_AT_RUN)):
                tar.add(path, arcname=str(path.relative_to(root)))
        _say(f"OK: packed upstream's suite for the app's target: {bundle}")
        return
    gtk = shlex.split(
        subprocess.run(
            ["pkg-config", "--libs", "gtk+-3.0"],  # noqa: S607
            capture_output=True,
            text=True,
            check=True,
        ).stdout,
    )
    subprocess.run(  # noqa: S603
        [
            cc,
            *objects,
            str(gmp / "lib/libgmp.a"),
            *link_flags,
            *gtk,
            "-lm",
            "-pthread",
            "-o",
            str(suite),
        ],
        check=True,
    )
    run_and_check(root, suite)


def dispatch(args: argparse.Namespace) -> None:
    """Check a saved log, run a built suite, or build one; raise SuiteError."""
    root = Path(args.root)
    if args.target not in {"host", "app"}:
        message = f"R47_SUITE_TARGET is host or app, not {args.target}"
        raise SuiteError(message)
    if args.log:
        text = Path(args.log).read_text(errors="replace")
        check(root, text, args.status, args.log)
    elif args.run:
        suite = Path(args.run).resolve()
        for needed in (suite, *(root / path for path in READ_AT_RUN)):
            if not needed.exists():
                message = (
                    f"no {needed}: unpack the suite's tar in the project root first."
                )
                raise SuiteError(message)
        run_and_check(root, suite)
    else:
        build_and_run(root, args.app_db, for_app=args.target == "app")


def main(argv: list[str] | None = None) -> int:
    """Parse the arguments, then check a log, run a built suite, or build one."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--root", required=True, help="the project root")
    parser.add_argument(
        "--app-db",
        default="",
        help="the release's compile_commands.json",
    )
    parser.add_argument("--log", default="", help="a saved suite log to check")
    parser.add_argument(
        "--status",
        type=int,
        default=1,
        help="the saved log's exit status",
    )
    parser.add_argument(
        "--target",
        default="host",
        help="host, or app to pack an arm64 suite",
    )
    parser.add_argument(
        "--run",
        default="",
        help="a suite built elsewhere, to run and check",
    )
    args = parser.parse_args(argv)
    try:
        dispatch(args)
    except SuiteError as error:
        _say(f"FAIL: {error}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
