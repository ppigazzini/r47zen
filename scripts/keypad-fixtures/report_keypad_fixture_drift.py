# A script report_keypad_fixture_drift.sh runs, not a package module.
# ruff: noqa: INP001
"""Report how exported keypad scenes differ from the tracked ones.

report_keypad_fixture_drift.sh runs this on the TRACKED scenes the JVM tests
read and the EXPORTED ones of today's core, and says when each verdict applies.
Each manifest field but the upstream commit and the scene list, each scene only
one side has, and each changed field, label, or meta byte of a scene is a
DRIFT line, at most 12 a scene. Labels come from upstream, so each is printed
JSON-quoted: none can start a line GitHub reads as a workflow command.

Exit status: 0 no drift, or drift with a new upstream commit; 1 drift with the
same upstream commit on both sides, which came from this repo.
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any, Final

_LANES: Final = ("primary", "f", "g", "letter", "aux")
_SHOWN: Final = 12

type Json = dict[str, Any]


def _load(directory: Path, name: str) -> Json:
    """Return a JSON file of a scene directory."""
    return json.loads((directory / name).read_text(encoding="utf-8"))


def _show(value: object) -> str:
    """Return a value JSON-quoted, as every DRIFT line prints it."""
    return json.dumps(value, ensure_ascii=False)


def _say(line: str) -> None:
    """Print a line of the report."""
    sys.stdout.write(f"{line}\n")


def manifest_drifts(old: Json, new: Json) -> list[str]:
    """Return a DRIFT line for each manifest field that differs."""
    return [
        f"DRIFT manifest: {field}: {_show(old.get(field))} -> {_show(new.get(field))}"
        for field in sorted((old.keys() | new.keys()) - {"upstreamCommit", "scenarios"})
        if old.get(field) != new.get(field)
    ]


def scene_changes(before: Json, after: Json, per_key: int) -> list[str]:
    """Return each change between two exports of one scene."""
    changes = [
        f"{field}: {_show(before.get(field))} -> {_show(after.get(field))}"
        for field in sorted((before.keys() | after.keys()) - {"labels", "meta"})
        if before.get(field) != after.get(field)
    ]
    for i, (a, b) in enumerate(zip(before["labels"], after["labels"], strict=False)):
        if a != b:
            slot = i % per_key
            lane = _LANES[slot] if slot < len(_LANES) else slot
            changes.append(
                f"labels[{i}] key {i // per_key + 1} {lane}: {_show(a)} -> {_show(b)}",
            )
    changes += [
        f"meta[{i}]: {a} -> {b}"
        for i, (a, b) in enumerate(zip(before["meta"], after["meta"], strict=False))
        if a != b
    ]
    changes += [
        f"{field}: {len(before[field])} entries -> {len(after[field])}"
        for field in ("labels", "meta")
        if len(before[field]) != len(after[field])
    ]
    return changes


def report(tracked: Path, exported: Path) -> int:
    """Print the drift between the two scene directories; return the status."""
    old, new = _load(tracked, "manifest.json"), _load(exported, "manifest.json")
    _say(
        f"keypad fixtures: tracked from upstream {old['upstreamCommit']}, "
        f"exported from {new['upstreamCommit']}",
    )
    manifest = manifest_drifts(old, new)
    for line in manifest:
        _say(line)
    old_files = {scene["name"]: scene["file"] for scene in old["scenarios"]}
    new_files = {scene["name"]: scene["file"] for scene in new["scenarios"]}
    drifted = set()
    for name in sorted(old_files.keys() ^ new_files.keys()):
        drifted.add(name)
        _say(f"DRIFT {name}: only {'tracked' if name in old_files else 'exported'}")
    for name in sorted(old_files.keys() & new_files.keys()):
        changes = scene_changes(
            _load(tracked, old_files[name]),
            _load(exported, new_files[name]),
            old["labelsPerKey"],
        )
        if changes:
            drifted.add(name)
        for change in changes[:_SHOWN]:
            _say(f"DRIFT {name}: {change}")
        if len(changes) > _SHOWN:
            _say(f"DRIFT {name}: and {len(changes) - _SHOWN} more")
    if not drifted and not manifest:
        _say("SUMMARY: no scene drifts")
        return 0
    scenes = len(old_files.keys() | new_files.keys())
    _say(
        f"SUMMARY: {len(drifted)} of {scenes} scenes drift"
        f"{', and the manifest' if manifest else ''}: re-export with "
        "scripts/keypad-fixtures/export_upstream_keypad_fixtures.sh and re-derive "
        "the goldens that read them",
    )
    if old["upstreamCommit"] == new["upstreamCommit"]:
        _say(
            "FAIL: the scenes moved with no upstream move: "
            "re-export them in the commit that changed them",
        )
        return 1
    return 0


def main(argv: list[str] | None = None) -> int:
    """Parse the two directories and report."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("tracked", type=Path, help="the tracked scenes")
    parser.add_argument("exported", type=Path, help="the scenes exported today")
    args = parser.parse_args(argv)
    return report(args.tracked, args.exported)


if __name__ == "__main__":
    sys.exit(main())
