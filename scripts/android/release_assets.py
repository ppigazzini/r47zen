# A script the release scripts run, not a package module.
# ruff: noqa: INP001
"""Read a GitHub release's assets, as `gh release view <tag> --json assets` writes them.

apk-count JSON
    Print how many assets end in .apk. require_green_ci_pair.sh reads a -dev
    release that carries one as proof that android-ci passed on its pair.

stale JSON -- UPLOADED...
    Print, one per line, each asset that is not one of the UPLOADED names: what
    a re-cut leaves behind, which stale_release_assets.sh says why it deletes.
    It prints nothing, and fails, unless the release holds every UPLOADED name,
    so a partial upload deletes nothing.

Exit status: 0 read; 1 an UPLOADED name the release lacks.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path


def _assets(path: Path) -> list[dict[str, object]]:
    """Return the release's asset entries; a release with none has an empty list."""
    return json.loads(path.read_text(encoding="utf-8")).get("assets") or []


def apk_count(path: Path) -> int:
    """Return how many assets are APKs."""
    return sum(
        1 for asset in _assets(path) if str(asset.get("name", "")).endswith(".apk")
    )


def stale(path: Path, uploaded: set[str]) -> tuple[list[str], set[str]]:
    """Return the stale names and the uploaded names the release lacks."""
    names = [str(asset["name"]) for asset in _assets(path)]
    missing = uploaded - set(names)
    return (
        [] if missing else [name for name in names if name not in uploaded]
    ), missing


def main(argv: list[str] | None = None) -> int:
    """Run the subcommand the arguments name."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    count = commands.add_parser("apk-count", help="count the APKs")
    count.add_argument("json", type=Path)
    left = commands.add_parser("stale", help="list what a re-cut leaves")
    left.add_argument("json", type=Path)
    left.add_argument("uploaded", nargs="+")
    args = parser.parse_args(argv)
    if args.command == "apk-count":
        sys.stdout.write(f"{apk_count(args.json)}\n")
        return 0
    names, missing = stale(args.json, set(args.uploaded))
    if missing:
        sys.stderr.write(
            f"The release lacks uploaded files {', '.join(sorted(missing))}; "
            "deleting nothing.\n",
        )
        return 1
    for name in names:
        sys.stdout.write(f"{name}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
