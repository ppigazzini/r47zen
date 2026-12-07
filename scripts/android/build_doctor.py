# A script build_android.sh runs, not a package module.
# ruff: noqa: INP001
"""Report, row by row, whether this host can run build_android.sh.

build_android.sh --doctor resolves the SDK, the NDK, CMake, and the pins as a
build does, then runs this with what it resolved; the rows read the host and
the tree against those facts. A row fails when the host lacks what the build
cannot provide: the build JDK, the SDK platform and build tools, the NDK,
CMake at the pinned version, the host tools and libraries upstream's Meson
needs, minizip when xlsxio is still to be built, or an app-module copy of the
core. Another installed NDK than the
pin warns. xlsxio, the fonts, the upstream lock, and the staged inputs, which
a full build provides, report without failing.

Exit status: 0 every row passed; 1 a row failed.
"""

from __future__ import annotations

import argparse
import os
import platform
import shutil
import subprocess
import sys
import tempfile
from dataclasses import dataclass
from pathlib import Path
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    from collections.abc import Callable, Iterator, Mapping, Sequence

HOST_TOOLS = ("meson", "ninja", "python3", "pkg-config")
HOST_LIBRARIES = ("gtk+-3.0", "freetype2", "gmp")
INSTALLS = (
    "on Debian or Ubuntu, bash scripts/android/install_linux_build_deps.sh installs"
)
# How long the upstream head lookup may take before the row says unreachable.
LS_REMOTE_SECONDS = 20


@dataclass(frozen=True)
class Row:
    """One line of the report; a failed row makes the doctor exit 1."""

    name: str
    text: str
    failed: bool = False


@dataclass(frozen=True)
class Host:
    """The machine as the doctor asks it; a test passes its own."""

    which: Callable[[str], str | None]
    run: Callable[[Sequence[str], float | None], subprocess.CompletedProcess[str]]


def run_command(
    argv: Sequence[str],
    timeout: float | None,
) -> subprocess.CompletedProcess[str]:
    """Run a probe; one that cannot start or times out reads as a failure."""
    try:
        # The argv is the doctor's own probe; only paths and versions vary.
        return subprocess.run(  # noqa: S603
            list(argv),
            capture_output=True,
            text=True,
            timeout=timeout,
            check=False,
        )
    except (OSError, subprocess.TimeoutExpired) as error:
        return subprocess.CompletedProcess(list(argv), 1, "", str(error))


def read_property(path: Path, key: str) -> str:
    """Return the last value a properties file gives key, or empty."""
    if not path.is_file():
        return ""
    prefix = f"{key}="
    values = [
        line[len(prefix) :]
        for line in path.read_text(encoding="utf-8").splitlines()
        if line.startswith(prefix)
    ]
    return values[-1] if values else ""


def _executable(path: Path) -> bool:
    return path.is_file() and os.access(path, os.X_OK)


def jdk_major(home: Path, host: Host) -> str | None:
    """Return the major version of the JDK at home, or None."""
    java = home / "bin" / "java"
    if not _executable(java):
        return None
    done = host.run([str(java), "-XshowSettings:properties", "-version"], None)
    for line in (done.stdout + done.stderr).splitlines():
        key, sep, value = line.strip().partition(" = ")
        if sep and key == "java.specification.version":
            return value.split(".")[0] or None
    return None


def jdk_homes(wanted: str, env: Mapping[str, str], host: Host) -> list[Path]:
    """Return where Gradle's toolchain detection looks on a plain host, in order.

    JAVA_HOME need not be the JDK: a toolchain resolves against every detected
    installation, so the doctor looks where Gradle looks.
    """
    homes = [Path(env["JAVA_HOME"])] if env.get("JAVA_HOME") else []
    java_home = Path("/usr/libexec/java_home")
    if platform.system() == "Darwin" and _executable(java_home):
        found = host.run([str(java_home), "-v", wanted], None).stdout.strip()
        if found:
            homes.append(Path(found))
    homes += sorted(Path("/usr/lib/jvm").glob("*"))
    if env.get("HOME"):
        homes += sorted(Path(env["HOME"], ".sdkman/candidates/java").glob("*"))
    homes += sorted(Path("/Library/Java/JavaVirtualMachines").glob("*/Contents/Home"))
    return homes


def jdk_row(wanted: str, homes: Sequence[Path], host: Host) -> Row:
    """Report the first installed JDK whose major version is the pin."""
    for home in homes:
        if home.is_dir() and jdk_major(home, host) == wanted:
            return Row("build jdk", f"{wanted} present ({home})")
    return Row(
        "build jdk",
        f"{wanted} missing (no installed JDK matches the toolchain pin)",
        failed=True,
    )


def sdk_rows(args: argparse.Namespace) -> Iterator[Row]:
    """Report the SDK root, the compile platform, the build tools, and the NDK."""
    sdk = args.sdk_root
    if Path(sdk).is_dir():
        yield Row("sdk root", sdk)
    else:
        yield Row("sdk root", f"missing ({sdk})", failed=True)
    # The build declares compileSdkMinor, so AGP resolves exactly one platform
    # id, android-<major>.<minor>, and no other installed minor stands in for it.
    platform_id = f"android-{args.compile_sdk}"
    if args.compile_sdk_minor:
        platform_id += f".{args.compile_sdk_minor}"
    present = Path(sdk, "platforms", platform_id).is_dir()
    yield Row(
        "compile sdk",
        f"{platform_id} {'present' if present else 'missing'}",
        failed=not present,
    )
    present = Path(sdk, "build-tools", args.build_tools).is_dir()
    yield Row(
        "build tools",
        f"{args.build_tools} {'present' if present else 'missing'}",
        failed=not present,
    )
    # An unpinned local build may resolve another installed NDK: that warns.
    if not args.ndk:
        yield Row(
            "ndk",
            f"missing (wanted {args.ndk_pin} under {sdk}/ndk)",
            failed=True,
        )
    elif args.ndk == args.ndk_pin:
        yield Row("ndk", f"{args.ndk} present")
    else:
        yield Row(
            "ndk",
            f"{args.ndk} present; WARNING: not the pinned {args.ndk_pin} that CI "
            "and releases build with",
        )


def cmake_row(sdk: str, wanted: str, host: Host) -> Row:
    """Report CMake: AGP asks for exactly the pinned version, from the SDK or PATH."""
    on_path = host.which("cmake")
    path_version = ""
    if on_path:
        lines = host.run(["cmake", "--version"], None).stdout.splitlines()
        if lines and lines[0].startswith("cmake version "):
            path_version = lines[0].removeprefix("cmake version ")
    if _executable(Path(sdk, "cmake", wanted, "bin", "cmake")):
        return Row("cmake", f"{wanted} present ({sdk}/cmake/{wanted})")
    if path_version == wanted:
        return Row("cmake", f"{wanted} present ({on_path})")
    other = f"; the cmake on PATH is {path_version}" if path_version else ""
    return Row("cmake", f"missing: the build wants {wanted}{other}", failed=True)


def host_rows(host: Host) -> Iterator[Row]:
    """Report the tools and libraries upstream's Meson build of build.sim needs."""
    for tool in HOST_TOOLS:
        found = host.which(tool)
        if found:
            yield Row(tool, f"present ({found})")
        else:
            yield Row(tool, f"missing; {INSTALLS} it", failed=True)
    if not host.which("pkg-config"):
        return
    missing = [
        library
        for library in HOST_LIBRARIES
        if host.run(["pkg-config", "--exists", library], None).returncode != 0
    ]
    if missing:
        yield Row(
            "host libraries",
            f"missing: {' '.join(missing)}; {INSTALLS} them",
            failed=True,
        )
    else:
        yield Row("host libraries", "gtk+-3.0, freetype2, and gmp present")


def provided_rows(args: argparse.Namespace, host: Host) -> Iterator[Row]:
    """Report xlsxio and the fonts, which a full build provides itself."""
    on_path = host.which("xlsxio_xlsx2csv")
    cached = Path(args.xlsxio_prefix, "bin", "xlsxio_xlsx2csv")
    if on_path:
        yield Row("xlsxio", f"ready on PATH ({on_path})")
    elif _executable(cached):
        yield Row("xlsxio", f"cached at {cached}")
    elif (
        host.which("pkg-config")
        and host.run(["pkg-config", "--exists", "minizip"], None).returncode != 0
    ):
        yield Row(
            "xlsxio",
            f"not built yet, and a full build needs minizip to build it; {INSTALLS} it",
            failed=True,
        )
    else:
        yield Row(
            "xlsxio",
            f"not built yet; a full build builds {args.xlsxio_commit} from "
            f"{args.xlsxio_url}",
        )
    fonts = Path(args.root, "res", "fonts")
    if fonts.is_dir() and all((fonts / name).is_file() for name in args.font):
        yield Row("font source", f"canonical root at {args.root}/res/fonts")
    else:
        yield Row(
            "font source",
            f"not hydrated yet; a full build syncs {args.root}/res/fonts from upstream",
        )


def upstream_rows(root: Path, host: Host) -> Iterator[Row]:
    """Report the lock and, when it pins a commit, whether upstream moved past it."""
    lock, source = root / "upstream.lock", root / "upstream.source"
    commit = read_property(lock, "upstream_commit")
    url = read_property(lock, "upstream_url") or read_property(source, "upstream_url")
    if not commit:
        state = "present without upstream_commit" if lock.is_file() else "absent"
        yield Row(
            "upstream lock",
            f"{state}; will follow latest from {url or 'unknown'}",
        )
        return
    yield Row("upstream lock", f"{commit} ({url})")
    # CI builds upstream HEAD, so a lock that trails it means local checks
    # verify another core than CI does. Pinning is allowed: this warns.
    ref = read_property(source, "upstream_ref") or "HEAD"
    listed = host.run(["git", "ls-remote", url, ref], LS_REMOTE_SECONDS).stdout.split()
    head = listed[0] if listed else ""
    if not head:
        yield Row(
            "upstream head",
            "unreachable; cannot tell whether the lock trails it",
        )
    elif head == commit:
        yield Row("upstream head", f"{head} (the lock is current)")
    else:
        yield Row(
            "upstream head",
            f"{head}; WARNING: the lock pins another commit, so local checks "
            "verify a different core than CI",
        )


def current_fingerprint(root: Path, host: Host) -> str | None:
    """Return the fingerprint of the inputs as they are now, or None."""
    with tempfile.TemporaryDirectory() as scratch:
        output = Path(scratch, "STAGED-INPUTS.properties")
        script = root / "scripts" / "android" / "compute_staged_native_inputs.sh"
        done = host.run(["bash", str(script), "--output", str(output)], None)
        if done.returncode != 0:
            return None
        return read_property(output, "R47_STAGED_INPUTS_COMBINED_FINGERPRINT")


def staged_row(root: Path, staged_inputs: str, host: Host) -> Row:
    """Report whether the staged tree still matches the canonical inputs."""
    staged = Path(staged_inputs)
    if not staged.is_file():
        return Row(
            "staged inputs",
            f"not staged yet; a full build stages {staged_inputs}",
        )
    core = read_property(staged, "R47_STAGED_CORE_VERSION")
    recorded = read_property(staged, "R47_STAGED_INPUTS_COMBINED_FINGERPRINT")
    current = current_fingerprint(root, host)
    if current is None:
        return Row(
            "staged inputs",
            "cannot verify against the canonical inputs; a full build re-stages them",
        )
    if recorded and recorded == current:
        return Row("staged inputs", f"current{f' (core {core})' if core else ''}")
    last = f" (last core {core})" if core else ""
    return Row("staged inputs", f"stale{last}; a full build re-stages them")


def rows(args: argparse.Namespace, host: Host, homes: Sequence[Path]) -> Iterator[Row]:
    """Yield every row in report order, each as soon as it is read."""
    root = Path(args.root)
    yield Row("defaults", args.defaults)
    yield jdk_row(args.jdk, homes, host)
    yield from sdk_rows(args)
    yield cmake_row(args.sdk_root, args.cmake, host)
    yield from host_rows(host)
    yield from provided_rows(args, host)
    yield from upstream_rows(root, host)
    yield staged_row(root, args.staged_inputs, host)
    present = [path for path in args.absent if Path(path).exists()]
    label = "app-module core copies"
    if present:
        yield Row(label, f"present ({', '.join(present)})", failed=True)
    else:
        yield Row(label, "absent")


def parse(argv: Sequence[str] | None) -> argparse.Namespace:
    """Read the facts build_android.sh resolved."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    required = (
        ("--root", "the repository root"),
        ("--defaults", "the defaults file the pins came from"),
        ("--jdk", "the build JDK's major version"),
        ("--sdk-root", "the Android SDK root"),
        ("--compile-sdk", "the compile SDK's major version"),
        ("--compile-sdk-minor", "its minor version, or empty"),
        ("--build-tools", "the build tools version"),
        ("--ndk", "the NDK the build resolved, or empty"),
        ("--ndk-pin", "the NDK CI and releases build with"),
        ("--cmake", "the CMake version AGP asks for"),
        ("--xlsxio-url", "the xlsxio source a full build fetches"),
        ("--xlsxio-commit", "the xlsxio commit it builds"),
        ("--xlsxio-prefix", "where a full build installs xlsxio"),
        ("--staged-inputs", "the staged tree's fingerprint file"),
    )
    for option, text in required:
        parser.add_argument(option, required=True, help=text)
    parser.add_argument("--font", action="append", default=[], help="a font input")
    parser.add_argument(
        "--absent",
        action="append",
        default=[],
        help="an app-module path that must stay absent",
    )
    return parser.parse_args(argv)


def main(argv: Sequence[str] | None = None) -> int:
    """Print the report; return 1 when a row failed."""
    args = parse(argv)
    host = Host(which=shutil.which, run=run_command)
    sys.stdout.write("R47 Android Doctor\n==================\n")
    failed = False
    for row in rows(args, host, jdk_homes(args.jdk, os.environ, host)):
        sys.stdout.write(f"{row.name:<22} {row.text}\n")
        sys.stdout.flush()
        failed = failed or row.failed
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())
