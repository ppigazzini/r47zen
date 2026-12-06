"""Hold the app's minSdk floor where old phones keep installing it.

The app installs on Android 7.0, API 24, and up, and that floor is the
maintainer's decision: it may fall and never rises. Three things could raise
it. `R47_DEFAULT_ANDROID_MIN_SDK` could move above `FLOOR`; `app/build.gradle`
could read the floor from somewhere a build can override; and a manifest could
carry `tools:overrideLibrary`, which lets a library that needs a newer API into
the app past AGP's manifest merger. Each check here first refuses a seeded
case. A library on the instrumented-test classpath, which the merger does not
check, is `:app:checkLibraryMinSdk`'s, proven by
`scripts/android/run_library_min_sdk_seed.sh`.
"""

from __future__ import annotations

import re
import shutil
import subprocess
import unittest
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import REPO_ROOT

if TYPE_CHECKING:
    from collections.abc import Mapping

FLOOR: Final = 24
_KEY: Final = "R47_DEFAULT_ANDROID_MIN_SDK"
_DEFAULTS: Final = REPO_ROOT / "android" / "r47-defaults.properties"
_BUILD: Final = REPO_ROOT / "android" / "app" / "build.gradle"
_READS_DEFAULT: Final = f"readDefaultInteger('{_KEY}')"


def floor_problems(defaults: str) -> list[str]:
    """Return why `defaults`, a properties text, would raise the floor."""
    values = re.findall(rf"^{_KEY}=(.*)$", defaults, re.MULTILINE)
    if len(values) != 1:
        return [f"{_KEY} is set {len(values)} times, not once"]
    value = values[0].strip()
    if not value.isdigit():
        return [f"{_KEY}={value} is not an API level"]
    if int(value) > FLOOR:
        reason = "old phones would stop installing the app"
        return [f"{_KEY}={value} rises above {FLOOR}: {reason}"]
    return []


def build_problems(build: str) -> list[str]:
    """Return why `build`, app/build.gradle's text, could set another floor."""
    assignments = re.findall(r"^\s*minSdk\s*=\s*(.+?)\s*$", build, re.MULTILINE)
    problems = [
        f"minSdk = {value} reads something besides {_KEY}"
        for value in assignments
        if value != _READS_DEFAULT
    ]
    if not assignments:
        problems.append("app/build.gradle sets no minSdk")
    if "r47.minSdk" in build:
        problems.append(
            "app/build.gradle reads an r47.minSdk property, which a build can raise",
        )
    return problems


def override_problems(texts: Mapping[str, str]) -> list[str]:
    """Return each file in `texts` that lets a library past the merger's floor."""
    return [
        f"{path} uses tools:overrideLibrary"
        for path, text in sorted(texts.items())
        if "overrideLibrary" in text
    ]


def _tracked(*patterns: str) -> dict[str, str]:
    """Return every tracked file matching `patterns`, with its text."""
    git = shutil.which("git")
    if git is None:
        message = "git is not on PATH, so the tracked files cannot be listed"
        raise AssertionError(message)
    # Fixed arguments: the pathspecs are literals.
    listed = subprocess.run(  # noqa: S603
        [git, "-C", str(REPO_ROOT), "ls-files", *patterns],
        capture_output=True,
        check=True,
        text=True,
    ).stdout.split()
    return {path: (REPO_ROOT / path).read_text(encoding="utf-8") for path in listed}


def _require(problems: list[str], what: str) -> None:
    """Fail with `problems` unless empty."""
    if problems:
        raise AssertionError(f"{what}:\n" + "\n".join(problems))


def _require_refused(problems: list[str], seed: str) -> None:
    """Fail unless a seeded case produced a problem."""
    if not problems:
        message = f"the check passed a seeded {seed}"
        raise AssertionError(message)


class MinSdkFloorContractTest(unittest.TestCase):
    """Nothing in the tree raises the app's minSdk above the floor."""

    def test_the_default_stays_at_the_floor(self) -> None:
        """The defaults key is one API level at or below `FLOOR`."""
        _require_refused(floor_problems(f"{_KEY}={FLOOR + 2}\n"), "default of 26")
        _require_refused(
            floor_problems(f"{_KEY}={FLOOR}\n{_KEY}={FLOOR}\n"),
            "second default",
        )
        _require(
            floor_problems(f"{_KEY}={FLOOR}\n"),
            "a default at the floor was refused",
        )
        _require(
            floor_problems(_DEFAULTS.read_text(encoding="utf-8")),
            "the defaults raise minSdk",
        )

    def test_the_build_reads_the_floor_only_from_the_default(self) -> None:
        """app/build.gradle's minSdk is the defaults key, with no override."""
        override = "project.findProperty('r47.minSdk')?.toInteger()"
        knob = f"minSdk = {override} ?: {_READS_DEFAULT}"
        _require_refused(build_problems(f"    {knob}\n"), "property override")
        _require(
            build_problems(f"        minSdk = {_READS_DEFAULT}\n"),
            "the default was refused",
        )
        _require(build_problems(_BUILD.read_text(encoding="utf-8")), "app/build.gradle")

    def test_no_manifest_lets_a_library_past_the_floor(self) -> None:
        """No tracked manifest or Gradle file uses tools:overrideLibrary."""
        seeded = {"m.xml": '<uses-sdk tools:overrideLibrary="org.example" />'}
        _require_refused(override_problems(seeded), "tools:overrideLibrary")
        texts = _tracked("*AndroidManifest.xml", "*.gradle", "*.gradle.kts")
        if not any(path.endswith("AndroidManifest.xml") for path in texts):
            message = "found no tracked AndroidManifest.xml, so checked none"
            raise AssertionError(message)
        _require(override_problems(texts), "a tracked file overrides a library's floor")


if __name__ == "__main__":
    unittest.main()
