# A script build_android.sh runs, not a package module.
# ruff: noqa: INP001
"""Fail unless a release build's ART profile covers the app's own code.

AGP compiles the app's baseline profile, android/app/src/main/baseline-prof.txt,
with the profiles its libraries ship, into the APK's assets/dexopt/baseline.prof.
This reads the text AGP compiles it from, maps each rule's class back through R8's
mapping when the build was minified, and counts the rules for a class of the app's
own package. None means the app's rules no longer reach the APK, whether the file
went or an AGP change stopped expanding its wildcards. It also requires the merged
manifest to register ProfileInstaller's initializer, which writes the profile on a
device that installed the APK outside Play; the app gets it through a library, so a
dependency change can drop it. The three paths are AGP's intermediates and outputs,
so a missing one fails, naming it.

Exit status: 0 passed; 1 no app rule, no initializer, or a missing file.
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

PROFILE = (
    "intermediates/combined_art_profile/release/compileReleaseArtProfile/"
    "baseline-prof.txt"
)
MAPPING = "outputs/mapping/release/mapping.txt"
MANIFEST = (
    "intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml"
)
INITIALIZER = "androidx.profileinstaller.ProfileInstallerInitializer"

_RULE_CLASS = re.compile(r"^[HSP]*L([^;]+);")


def renamed_classes(mapping: str) -> dict[str, str]:
    """Return each class R8 renamed, by its new name, with its source name."""
    renamed = {}
    for line in mapping.splitlines():
        if line[:1] in {"", " ", "#"} or " -> " not in line:
            continue
        source, new = line.rstrip(":").split(" -> ", 1)
        renamed[new] = source
    return renamed


def app_rules(profile: str, renamed: dict[str, str], package: str) -> dict[str, int]:
    """Return the number of rules for each class of the package, by source name."""
    counts: dict[str, int] = {}
    for rule in profile.splitlines():
        match = _RULE_CLASS.match(rule.strip())
        if not match:
            continue
        name = match.group(1).replace("/", ".")
        source = renamed.get(name, name)
        if source.startswith(package + "."):
            counts[source] = counts.get(source, 0) + 1
    return counts


def main(argv: list[str]) -> int:
    """Check the build directory; print the counts or each problem."""
    parser = argparse.ArgumentParser(description=__doc__.split("\n", 1)[0])
    parser.add_argument("--build-dir", type=Path, required=True)
    parser.add_argument("--package", required=True)
    args = parser.parse_args(argv)

    profile_path = args.build_dir / PROFILE
    manifest_path = args.build_dir / MANIFEST
    mapping_path = args.build_dir / MAPPING
    problems = [
        f"no {path}: AGP wrote none, or moved it"
        for path in (profile_path, manifest_path)
        if not path.is_file()
    ]
    counts: dict[str, int] = {}
    if not problems:
        renamed = {}
        if mapping_path.is_file():
            renamed = renamed_classes(mapping_path.read_text(encoding="utf-8"))
        profile = profile_path.read_text(encoding="utf-8")
        counts = app_rules(profile, renamed, args.package)
        if not counts:
            problems.append(
                f"{profile_path} holds no rule for a class of {args.package}"
            )
        if INITIALIZER not in manifest_path.read_text(encoding="utf-8"):
            problems.append(f"{manifest_path} registers no {INITIALIZER}")
    if problems:
        for problem in problems:
            sys.stderr.write(f"ART profile: {problem}\n")
        return 1
    rules = sum(counts.values())
    sys.stdout.write(
        f"ART profile: {rules} rules for {len(counts)} classes of {args.package}, "
        "and ProfileInstaller registered\n"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
