"""Lock the native keypad-snapshot wire format to the Kotlin decoder and fixtures.

The native bridge fills a keypad-snapshot meta lane array and a per-key label
grid whose dimensions the Kotlin `KeypadSnapshot` decoder and the exported test
fixtures must agree on, byte for byte, across the JNI boundary. A drift in the
key count, labels-per-key, label-slot order, or total meta length silently
misdecodes every key's labels and metadata, a scene flag bit that moves on one
side alone is read as another flag, and a layout class renumbered on one side
lays a key's labels out as another class.

This is a genuine three-source oracle: it parses the `R47_KEYPAD_*` enum in
`keypad_fixture_bridge.h`, the `KeypadSnapshot` `const val`s, and the exported
`manifest.json`, and proves they still agree. Nothing else pinned the native
producer to the Kotlin consumer.

Each label mode the header names is the `MainKeyDynamicMode` of its code, and every
Kotlin code is a native mode, so a renumbered mode, which the core would read as ON,
fails here; a seeded renumbering and an empty parse fail first. Each softkey mark
upstream's `radioButtonCatalog.h` numbers is a `SoftkeyMark` of the same code, both
ways, and its `NOVAL` is the decoder's `NO_VALUE`, so a mark upstream adds fails here
rather than draw as `UNKNOWN`; a seeded new mark, a renumbered one, and an empty parse
fail first. The header is read through `_keypad_wire.py`, the one place a Python reader
of the fixtures takes the layout from, so no deriver or test keeps a slot or offset of
its own; a seeded header with a meta lane inserted and two slots swapped must move every
index that reader derives. It also runs the drift report,
`report_keypad_fixture_drift.py`, on a seeded copy of the scenes: a label changed under
the same upstream commit fails, the same label after an upstream move passes, and the
report prints the label JSON-quoted.
"""

from __future__ import annotations

import json
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from typing import Final

from r47_contracts._keypad_wire import (
    KEYPAD_BRIDGE_HEADER,
    keypad_wire_layout,
    label_index,
    lane_slots,
)
from r47_contracts._kotlin_sources import kotlin_sources_declaring
from r47_contracts._repo_paths import KEYPAD_FIXTURES_ROOT, REPO_ROOT

_KOTLIN_SNAPSHOT: Final = kotlin_sources_declaring("KeypadSceneContract")[0]
_KOTLIN_LABEL_MODES: Final = kotlin_sources_declaring("MainKeyDynamicMode")[0]
_FIXTURE_MANIFEST: Final = KEYPAD_FIXTURES_ROOT / "manifest.json"
_DRIFT_REPORT: Final = (
    REPO_ROOT / "scripts" / "keypad-fixtures" / "report_keypad_fixture_drift.py"
)

_KOTLIN_CONST: Final = re.compile(r"const val (?P<name>\w+)\s*=\s*(?P<expr>.+)")
_LABEL_SLOT_NAMES: Final = (
    "LABEL_PRIMARY",
    "LABEL_F",
    "LABEL_G",
    "LABEL_LETTER",
)


def _native_constants() -> dict[str, int]:
    """Return the header's layout, through the one reader every Python user has."""
    return keypad_wire_layout()


def _kotlin_scene_flags() -> dict[str, int]:
    """Read every `SCENE_FLAG_* = 1 shl n` constant from the Kotlin snapshot."""
    text = _KOTLIN_SNAPSHOT.read_text(encoding="utf-8")
    return {
        match.group(1): 1 << int(match.group(2))
        for match in re.finditer(r"const val (SCENE_FLAG_\w+)\s*=\s*1 shl (\d+)", text)
    }


def _kotlin_int(name: str) -> int:
    """Read a direct integer `const val` from the Kotlin snapshot source."""
    text = _KOTLIN_SNAPSHOT.read_text(encoding="utf-8")
    match = re.search(rf"const val {name}\s*=\s*(-?\d+)", text)
    if match is None:
        message = f"const val {name} not found in {_KOTLIN_SNAPSHOT}"
        raise AssertionError(message)
    return int(match.group(1))


_UPSTREAM_MARKS: Final = (
    REPO_ROOT / "src" / "c47" / "c47Extensions" / "radioButtonCatalog.h"
)
_MARK_KINDS: Final = {"RB": "RADIO", "CB": "CHECK", "MB": "MENU"}


def upstream_marks(text: str) -> dict[str, int]:
    """Return the softkey marks upstream defines, by their Kotlin names."""
    return {
        f"{_MARK_KINDS[kind]}_{state}": int(value)
        for kind, state, value in re.findall(
            r"^#define (RB|CB|MB)_(FALSE|TRUE)\s+(-?\d+)\b",
            text,
            re.MULTILINE,
        )
    }


def kotlin_marks(text: str) -> dict[str, int]:
    """Return every SoftkeyMark entry but UNKNOWN, with its ordinal, its code."""
    body = re.search(r"enum class SoftkeyMark \{(.*?);", text, re.DOTALL)
    names = re.findall(r"\b([A-Z][A-Z_]+)\b", body.group(1)) if body else []
    return {name: index for index, name in enumerate(names) if name != "UNKNOWN"}


def mark_problems(upstream: dict[str, int], kotlin: dict[str, int]) -> list[str]:
    """Return each mark the two sides number differently, both ways."""
    if not upstream or not kotlin:
        counts = f"{len(upstream)} upstream and {len(kotlin)} Kotlin marks"
        return [f"parsed {counts}, so compared none"]
    return [
        f"{name}: upstream {upstream.get(name)}, Kotlin {kotlin.get(name)}"
        for name in sorted(upstream.keys() | kotlin.keys())
        if upstream.get(name) != kotlin.get(name)
    ]


def kotlin_label_modes(text: str) -> dict[str, int]:
    """Return every MainKeyDynamicMode entry's nativeCode, a borrowed one resolved."""
    body = re.search(r"enum class MainKeyDynamicMode\(.*?\) \{(.*?);", text, re.DOTALL)
    codes: dict[str, int] = {}
    for name, code in re.findall(
        r'\b([A-Z]+)\(storageValue = "\w+", nativeCode = (\d+|[A-Z]+\.nativeCode)\)',
        body.group(1) if body else "",
    ):
        borrowed = code.removesuffix(".nativeCode")
        codes[name] = int(code) if code.isdigit() else codes[borrowed]
    return codes


def label_mode_problems(native: dict[str, int], kotlin: dict[str, int]) -> list[str]:
    """Return each native mode Kotlin numbers otherwise, and each code native lacks."""
    if not native or not kotlin:
        counts = f"{len(native)} native and {len(kotlin)} Kotlin label modes"
        return [f"parsed {counts}, so compared none"]
    problems = [
        f"{name}: native {code}, Kotlin {kotlin.get(name)}"
        for name, code in sorted(native.items())
        if kotlin.get(name) != code
    ]
    problems += [
        f"{name}: Kotlin's code {code} is no native mode"
        for name, code in sorted(kotlin.items())
        if code not in native.values()
    ]
    return problems


def layout_class_problems(
    native: dict[str, int],
    kotlin: dict[str, int],
) -> list[str]:
    """Return each layout class the two sides number differently, both ways."""
    if not native or not kotlin:
        counts = f"{len(native)} native and {len(kotlin)} Kotlin layout classes"
        return [f"parsed {counts}, so compared none"]
    return [
        f"{name}: native {native.get(name)}, Kotlin {kotlin.get(name)}"
        for name in sorted(native.keys() | kotlin.keys())
        if native.get(name) != kotlin.get(name)
    ]


def _manifest() -> dict[str, object]:
    """Load the exported keypad fixture manifest."""
    return json.loads(_FIXTURE_MANIFEST.read_text(encoding="utf-8"))


def _kotlin_offset_constants() -> dict[str, int]:
    """Resolve the additively-defined Kotlin const vals in snapshot file order.

    Only integer literals and sums of already-resolved names are evaluated, so
    bit-shift expressions (the SCENE_FLAG_* flags) are skipped rather than
    parsed. This yields the KEY_COUNT-derived META_* lane offsets without the
    `shl` handling the shared const parser lacks.
    """
    values: dict[str, int] = {}
    for line in _KOTLIN_SNAPSHOT.read_text(encoding="utf-8").splitlines():
        match = _KOTLIN_CONST.search(line)
        if match is None:
            continue
        total = 0
        resolved = True
        for term in match.group("expr").split("+"):
            token = term.strip()
            if token.isdigit():
                total += int(token)
            elif token in values:
                total += values[token]
            else:
                resolved = False
                break
        if resolved:
            values[match.group("name")] = total
    return values


class KeypadSnapshotWireContractTest(unittest.TestCase):
    """Verify the native producer, Kotlin decoder, and fixtures share one format."""

    def test_key_count_agrees_across_sources(self) -> None:
        """Native, Kotlin, and fixture key counts must be identical."""
        native = _native_constants()["KEY_COUNT"]
        kotlin = _kotlin_int("KEY_COUNT")
        manifest = _manifest()["keyCount"]
        if not native == kotlin == manifest:
            message = (
                "keypad KEY_COUNT drift: native="
                f"{native} kotlin={kotlin} manifest={manifest}"
            )
            raise AssertionError(message)

    def test_main_key_count_agrees_across_sources(self) -> None:
        """Native and Kotlin split the key codes at the same main key."""
        native = _native_constants()["MAIN_KEY_COUNT"]
        kotlin = _kotlin_int("MAIN_KEY_COUNT")
        key_count = _native_constants()["KEY_COUNT"]
        if not native == kotlin < key_count:
            message = (
                "keypad MAIN_KEY_COUNT drift: native="
                f"{native} kotlin={kotlin} key count={key_count}"
            )
            raise AssertionError(message)

    def test_labels_per_key_agrees_across_sources(self) -> None:
        """Native, Kotlin, and fixture labels-per-key must be identical."""
        native = _native_constants()["LABELS_PER_KEY"]
        kotlin = _kotlin_int("LABELS_PER_KEY")
        manifest = _manifest()["labelsPerKey"]
        if not native == kotlin == manifest:
            message = (
                "keypad LABELS_PER_KEY drift: native="
                f"{native} kotlin={kotlin} manifest={manifest}"
            )
            raise AssertionError(message)

    def test_label_slot_indices_match_and_are_sequential(self) -> None:
        """The four label slots must share index 0..3 in native and Kotlin."""
        native = _native_constants()
        native_slots = [native[name] for name in _LABEL_SLOT_NAMES]
        kotlin_slots = [_kotlin_int(name) for name in _LABEL_SLOT_NAMES]
        expected = list(range(len(_LABEL_SLOT_NAMES)))
        if native_slots != expected or kotlin_slots != expected:
            message = (
                "keypad label-slot indices drift: native="
                f"{native_slots} kotlin={kotlin_slots} expected={expected}"
            )
            raise AssertionError(message)

    def test_meta_length_matches_fixture(self) -> None:
        """The native total meta lane length must equal the exported manifest."""
        native = _native_constants()["META_LENGTH"]
        manifest = _manifest()["metaLength"]
        if native != manifest:
            message = f"keypad META_LENGTH drift: native={native} manifest={manifest}"
            raise AssertionError(message)

    def test_meta_lane_offsets_match_native(self) -> None:
        """Every META_* lane offset must share its index in native and Kotlin."""
        native = _native_constants()
        kotlin = _kotlin_offset_constants()
        meta_names = sorted(name for name in native if name.startswith("META_"))
        if not meta_names:
            message = "no META_* offsets parsed from the native enum"
            raise AssertionError(message)
        mismatches = {
            name: (native[name], kotlin.get(name))
            for name in meta_names
            if native[name] != kotlin.get(name)
        }
        if mismatches:
            message = f"keypad meta lane offset drift (native, kotlin): {mismatches}"
            raise AssertionError(message)

    def test_scene_flags_match_kotlin(self) -> None:
        """Every scene flag must be the same bit in native and Kotlin, both ways."""
        native = {
            name: value
            for name, value in _native_constants().items()
            if name.startswith("SCENE_FLAG_")
        }
        kotlin = _kotlin_scene_flags()
        if not native:
            message = "no SCENE_FLAG_* bits parsed from the native enum"
            raise AssertionError(message)
        if native != kotlin:
            message = f"keypad scene flag drift: native={native} kotlin={kotlin}"
            raise AssertionError(message)

    def test_layout_classes_match_kotlin(self) -> None:
        """Every layout class is the same number in native and Kotlin, both ways.

        A key's class crosses JNI in its meta lane, and the renderer lays the
        key's labels out by it, so a class renumbered on one side draws as
        another with no error.
        """
        native = {
            name: value
            for name, value in _native_constants().items()
            if name.startswith("LAYOUT_CLASS_")
        }
        kotlin = {
            name: value
            for name, value in _kotlin_offset_constants().items()
            if name.startswith("LAYOUT_CLASS_")
        }
        renumbered = {**native, "LAYOUT_CLASS_ALPHA": len(native)}
        if not layout_class_problems(renumbered, kotlin) or not layout_class_problems(
            {},
            kotlin,
        ):
            message = "the class comparison passed a seeded drift or an empty parse"
            raise AssertionError(message)
        problems = layout_class_problems(native, kotlin)
        if problems:
            raise AssertionError("\n".join(problems))

    def test_softkey_marks_match_upstream(self) -> None:
        """Every mark upstream numbers is a SoftkeyMark of that code, both ways.

        The overlay lane passes upstream's mark through, so a mark upstream adds
        decodes to UNKNOWN and draws nothing until the enum names it; this fails
        on that day. NOVAL, no mark, is the decoder's NO_VALUE.
        """
        upstream_text = _UPSTREAM_MARKS.read_text(encoding="utf-8")
        kotlin_text = _KOTLIN_SNAPSHOT.read_text(encoding="utf-8")
        upstream, kotlin = upstream_marks(upstream_text), kotlin_marks(kotlin_text)
        seeded = upstream_marks(
            upstream_text + "#define MB_HALF 6\n#define CB_TRUE 9\n",
        )
        if not mark_problems({**seeded, "RADIO_HALF": 6}, kotlin) or not mark_problems(
            {},
            kotlin,
        ):
            message = "the mark comparison passed a seeded drift or an empty parse"
            raise AssertionError(message)
        problems = mark_problems(upstream, kotlin)
        noval = re.search(r"^#define NOVAL\s+(-?\d+)", upstream_text, re.MULTILINE)
        no_value = _kotlin_int("NO_VALUE")
        if noval is None or int(noval.group(1)) != no_value:
            problems.append(f"upstream NOVAL is not the decoder's NO_VALUE {no_value}")
        if problems:
            raise AssertionError("\n".join(problems))

    def test_main_label_modes_match_kotlin(self) -> None:
        """Every label mode the core resolves is the MainKeyDynamicMode of its code.

        The mode crosses JNI as MainKeyDynamicMode.nativeCode, and the core reads
        a code it does not know as ON, so a drift shows the wrong labels, not an
        error. VIRTUOSO borrows OFF's code.
        """
        native = {
            name.removeprefix("MAIN_LABEL_MODE_"): value
            for name, value in _native_constants().items()
            if name.startswith("MAIN_LABEL_MODE_")
        }
        kotlin = kotlin_label_modes(_KOTLIN_LABEL_MODES.read_text(encoding="utf-8"))
        renumbered = {**native, "ALPHA": 2}
        if not label_mode_problems(renumbered, kotlin) or not label_mode_problems(
            {},
            kotlin,
        ):
            message = "the mode comparison passed a seeded drift or an empty parse"
            raise AssertionError(message)
        problems = label_mode_problems(native, kotlin)
        if problems:
            raise AssertionError("\n".join(problems))

    def test_the_python_readers_follow_a_seeded_header(self) -> None:
        """A meta lane inserted and two slots swapped move every derived index."""
        text = KEYPAD_BRIDGE_HEADER.read_text(encoding="utf-8")
        seeded = text.replace(
            "R47_KEYPAD_LABEL_F = 1,\n  R47_KEYPAD_LABEL_G = 2,",
            "R47_KEYPAD_LABEL_F = 2,\n  R47_KEYPAD_LABEL_G = 1,",
        ).replace(
            "R47_KEYPAD_META_STYLE_ROLE_OFFSET =\n"
            "      R47_KEYPAD_META_FN_PREVIEW_NOP_OR_EXECUTED + 1,",
            "R47_KEYPAD_META_SEEDED = R47_KEYPAD_META_FN_PREVIEW_NOP_OR_EXECUTED + 1,\n"
            "  R47_KEYPAD_META_STYLE_ROLE_OFFSET = R47_KEYPAD_META_SEEDED + 1,",
        )
        if "R47_KEYPAD_META_SEEDED" not in seeded or "LABEL_F = 2" not in seeded:
            message = "the seed no longer applies to the header; update this test"
            raise AssertionError(message)
        live = keypad_wire_layout()
        with tempfile.TemporaryDirectory() as scratch:
            header = Path(scratch) / "keypad_fixture_bridge.h"
            header.write_text(seeded, encoding="utf-8")
            moved = keypad_wire_layout(header)
        wrong = [
            f"{what}: {got}, expected {want}"
            for what, got, want in (
                (
                    "style role offset",
                    moved["META_STYLE_ROLE_OFFSET"],
                    live["META_STYLE_ROLE_OFFSET"] + 1,
                ),
                ("meta length", moved["META_LENGTH"], live["META_LENGTH"] + 1),
                ("f slot", lane_slots(moved)["f"], lane_slots(live)["g"]),
                (
                    "key 23's g label",
                    label_index(moved, 23, "g"),
                    label_index(live, 23, "f"),
                ),
            )
            if got != want
        ]
        if wrong:
            raise AssertionError("\n".join(wrong))

    def test_the_drift_report_fails_only_drift_this_repo_made(self) -> None:
        """A seeded label fails under the same upstream commit and passes a new one."""
        with tempfile.TemporaryDirectory() as scratch:
            exported = Path(scratch) / "exported"
            shutil.copytree(KEYPAD_FIXTURES_ROOT, exported)
            verdicts = {"unchanged": _drift_report(exported)}
            manifest = json.loads(_FIXTURE_MANIFEST.read_text(encoding="utf-8"))
            scene = exported / manifest["scenarios"][0]["file"]
            data = json.loads(scene.read_text(encoding="utf-8"))
            data["labels"][5] = "::warning::seeded"
            scene.write_text(json.dumps(data), encoding="utf-8")
            verdicts["a label, same upstream"] = _drift_report(exported)
            manifest["upstreamCommit"] = "0" * 40
            (exported / "manifest.json").write_text(
                json.dumps(manifest),
                encoding="utf-8",
            )
            verdicts["a label, upstream moved"] = _drift_report(exported)
        wrong = [
            f"{case}: exit {status}, expected {want}; it printed:\n{report}"
            for case, want, (status, report) in (
                ("unchanged", 0, verdicts["unchanged"]),
                ("a label, same upstream", 1, verdicts["a label, same upstream"]),
                ("a label, upstream moved", 0, verdicts["a label, upstream moved"]),
            )
            if status != want
            or (case != "unchanged") != ('"::warning::seeded"' in report)
            or any(line.startswith("::") for line in report.splitlines())
        ]
        if wrong:
            raise AssertionError("\n".join(wrong))


def _drift_report(exported: Path) -> tuple[int, str]:
    """Run the drift report on the tracked scenes and an exported copy."""
    # Fixed arguments: this interpreter, a tracked script, and two directories.
    result = subprocess.run(  # noqa: S603
        [
            sys.executable,
            "-I",
            str(_DRIFT_REPORT),
            str(KEYPAD_FIXTURES_ROOT),
            str(exported),
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    return result.returncode, result.stdout + result.stderr


if __name__ == "__main__":
    unittest.main()
