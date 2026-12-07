"""Hold the app's baseline profile to its code, and its build check to fixtures.

android/app/src/main/baseline-prof.txt holds two rules: every method of every
class under the app's package, as hot, startup, and post-startup, and every
class, so ART compiles the app's own code ahead of time from the first launch,
where without it the code runs interpreted until the JIT warms up. The package is
the application ID in android/r47-defaults.properties, and every main Kotlin
source must declare a package under it, or its code is outside the profile.
scripts/android/check_art_profile.py, which build_android.sh runs after a release
build, is fed fixture builds here: a minified and an unminified one pass, and each
way the app's rules or ProfileInstaller can go missing fails.
"""

from __future__ import annotations

import re
import subprocess
import sys
from typing import TYPE_CHECKING, Final

from r47_contracts._repo_paths import ANDROID_APP_ROOT, REPO_ROOT

if TYPE_CHECKING:
    from pathlib import Path

PROFILE: Final = ANDROID_APP_ROOT / "baseline-prof.txt"
DEFAULTS: Final = REPO_ROOT / "android" / "r47-defaults.properties"
CHECK: Final = REPO_ROOT / "scripts" / "android" / "check_art_profile.py"

_PACKAGE: Final = re.compile(r"^package\s+([\w.]+)", re.MULTILINE)


def application_id() -> str:
    """Return the application ID the defaults file sets."""
    for line in DEFAULTS.read_text(encoding="utf-8").splitlines():
        key, _, value = line.partition("=")
        if key == "R47_DEFAULT_ANDROID_APPLICATION_ID":
            return value.strip()
    message = f"{DEFAULTS} sets no R47_DEFAULT_ANDROID_APPLICATION_ID"
    raise AssertionError(message)


def test_the_profile_names_the_app_package() -> None:
    """The tracked profile is the two wildcard rules over the application ID."""
    root = application_id().replace(".", "/")
    assert PROFILE.read_text(encoding="utf-8").splitlines() == [
        f"HSPL{root}/**;->**(**)**",
        f"L{root}/**;",
    ]


def test_every_main_source_is_under_the_profile() -> None:
    """A main Kotlin source in another package would run outside the profile."""
    package = application_id()
    sources = sorted((ANDROID_APP_ROOT / "java").rglob("*.kt"))
    assert sources
    outside = []
    for source in sources:
        match = _PACKAGE.search(source.read_text(encoding="utf-8"))
        declared = match.group(1) if match else ""
        if declared != package and not declared.startswith(package + "."):
            outside.append(f"{source.name}: {declared or 'no package'}")
    assert outside == []


_MANIFEST: Final = (
    '<manifest><provider android:name="androidx.startup.InitializationProvider">'
    '<meta-data android:name="androidx.profileinstaller.ProfileInstallerInitializer"/>'
    "</provider></manifest>\n"
)
_PROFILE_PATH: Final = (
    "intermediates/combined_art_profile/release/compileReleaseArtProfile/"
    "baseline-prof.txt"
)
_MANIFEST_PATH: Final = (
    "intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml"
)
_MAPPING_PATH: Final = "outputs/mapping/release/mapping.txt"


def build(
    root: Path, profile: str, *, mapping: str | None = None, manifest: str = _MANIFEST
) -> Path:
    """Write a fixture build directory and return it."""
    for relative, text in (
        (_PROFILE_PATH, profile),
        (_MANIFEST_PATH, manifest),
        (_MAPPING_PATH, mapping),
    ):
        if text is not None:
            path = root / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text, encoding="utf-8")
    return root


def run_check(build_dir: Path) -> subprocess.CompletedProcess[str]:
    """Run the check on a fixture build for the app's package."""
    # Fixed arguments: the interpreter running this test and a tracked script.
    return subprocess.run(  # noqa: S603
        [
            sys.executable,
            "-I",
            str(CHECK),
            "--build-dir",
            str(build_dir),
            "--package",
            "io.github.ppigazzini.r47zen",
        ],
        capture_output=True,
        check=False,
        text=True,
    )


_LIBRARY_RULE: Final = "HSPLandroidx/core/app/ActivityCompat;->a()V\n"
_MINIFIED_MAPPING: Final = (
    "# compiler: R8\n"
    "io.github.ppigazzini.r47zen.MainActivity -> a:\n"
    "    void onCreate() -> b\n"
    "io.github.ppigazzini.r47zenx.Other -> c:\n"
)


def test_a_minified_build_passes(tmp_path: Path) -> None:
    """Rules renamed by R8 count for the class they came from."""
    result = run_check(
        build(
            tmp_path, _LIBRARY_RULE + "HSPLa;->b()V\nLa;\n", mapping=_MINIFIED_MAPPING
        )
    )
    assert result.returncode == 0, result.stderr
    assert "2 rules for 1 classes" in result.stdout


def test_an_unminified_build_passes(tmp_path: Path) -> None:
    """With no mapping, a rule names the class by its own name."""
    profile = _LIBRARY_RULE + "HSPLio/github/ppigazzini/r47zen/ui/Keypad;->draw()V\n"
    result = run_check(build(tmp_path, profile))
    assert result.returncode == 0, result.stderr


def test_each_missing_piece_fails(tmp_path: Path) -> None:
    """No app rule, a look-alike package, no initializer, or no file fails."""
    cases = {
        "only library rules": build(tmp_path / "a", _LIBRARY_RULE),
        "a package that only starts the same": build(
            tmp_path / "b", "HSPLc;->d()V\n", mapping=_MINIFIED_MAPPING
        ),
        "no ProfileInstaller": build(
            tmp_path / "c",
            "HSPLa;->b()V\n",
            mapping=_MINIFIED_MAPPING,
            manifest="<manifest/>\n",
        ),
        "no profile": tmp_path / "d",
    }
    (tmp_path / "d").mkdir()
    for what, build_dir in cases.items():
        result = run_check(build_dir)
        assert result.returncode == 1, what
        assert "ART profile: " in result.stderr, what
