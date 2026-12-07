"""Prove the contract-data schemas and the geometry analysis refuse what they claim.

`_contract_data.py` checks each hand-maintained input against a valgebra
schema as it loads, and `validate_geometry_dataset.analyze` is the one check on
the measured dataset that is not another hand copy. Each is held here on the
canonical inputs and on mutated copies of them: an unknown key, a missing key,
JSON `true` for a measurement, a misspelled family, and a bad color are
refused at load, and so is a value each single-field rule of the UI contract
forbids, such as a width at zero or below or a ratio above 1. `analyze`
refuses a dataset with no entry, an entry of an unknown family, and a dataset
missing a family it analyzes, which it would otherwise skip and pass.

The seeded field values include a negative width, a ratio of 7 or 0, an alpha of 256 or
-1, and a zero period; `analyze` finds nothing in the canonical dataset, and its
misspelled family moves a matrix key 7 px.
"""

from __future__ import annotations

import json
import unittest
from typing import TYPE_CHECKING

from r47_contracts._contract_data import ANDROID_UI_CONTRACT, PHYSICAL_GEOMETRY
from r47_contracts._repo_paths import (
    R47_ANDROID_UI_CONTRACT_PATH,
    R47_PHYSICAL_GEOMETRY_DATA_PATH,
)
from r47_contracts.validate_geometry_dataset import (
    analyze,
    load_raw_entries_from_document,
)

if TYPE_CHECKING:
    from collections.abc import Callable


def _geometry() -> dict[str, object]:
    """Return a fresh copy of the canonical physical dataset."""
    loaded: dict[str, object] = json.loads(
        R47_PHYSICAL_GEOMETRY_DATA_PATH.read_text(encoding="utf-8"),
    )
    return loaded


def _tables(document: dict[str, object]) -> list[dict[str, object]]:
    """Return the tables of `document`."""
    tables = document["tables"]
    if not isinstance(tables, list):
        message = "the dataset has no table list"
        raise TypeError(message)
    return [table for table in tables if isinstance(table, dict)]


def _entries(document: dict[str, object]) -> list[dict[str, object]]:
    """Return every entry of every table in `document`."""
    return [
        entry
        for table in _tables(document)
        if isinstance(entries := table["entries"], list)
        for entry in entries
        if isinstance(entry, dict)
    ]


def _first_color(value: object) -> dict[str, object] | None:
    """Return the mapping that holds the first `#AARRGGBB` value under `value`."""
    if isinstance(value, dict):
        for key, item in value.items():
            if isinstance(item, str) and item.startswith("#") and len(item) == 9:  # noqa: PLR2004
                return {"owner": value, "key": key}
            found = _first_color(item)
            if found is not None:
                return found
    elif isinstance(value, list):
        for item in value:
            found = _first_color(item)
            if found is not None:
                return found
    return None


class ContractSchemasTest(unittest.TestCase):
    """Each refusal is seen on a mutated copy of the canonical input."""

    def test_the_canonical_inputs_hold(self) -> None:
        """Both inputs as tracked pass their schema, and analyze finds nothing."""
        ui = json.loads(R47_ANDROID_UI_CONTRACT_PATH.read_text(encoding="utf-8"))
        geometry_holds = PHYSICAL_GEOMETRY.is_valid(_geometry())
        if not geometry_holds or not ANDROID_UI_CONTRACT.is_valid(ui):
            message = "a canonical input fails its own schema"
            raise AssertionError(message)
        errors = analyze(load_raw_entries_from_document(_geometry()))
        if errors:
            message = f"analyze finds errors in the canonical dataset: {errors}"
            raise AssertionError(message)

    def test_the_geometry_schema_refuses_a_bad_entry(self) -> None:
        """Each mutation of one entry is refused at load."""
        mutations: dict[str, Callable[[dict[str, object]], object]] = {
            "an unknown key": lambda entry: entry.update(extra=1),
            "a missing key": lambda entry: entry.pop("span"),
            "true for a measurement": lambda entry: entry.update(start=True),
            "a misspelled family": lambda entry: entry.update(family="matrix_4x4x"),
        }
        for name, mutate in mutations.items():
            document = _geometry()
            mutate(_entries(document)[0])
            if PHYSICAL_GEOMETRY.is_valid(document):
                message = f"the geometry schema admits {name}"
                raise AssertionError(message)

    def test_the_ui_contract_schema_refuses_a_bad_color(self) -> None:
        """An ARGB value that is not hex is refused at load."""
        document = json.loads(R47_ANDROID_UI_CONTRACT_PATH.read_text(encoding="utf-8"))
        color = _first_color(document)
        if color is None:
            message = "the UI contract holds no ARGB value to seed"
            raise AssertionError(message)
        owner = color["owner"]
        if isinstance(owner, dict):
            owner[str(color["key"])] = "#GGGGGGGG"
        if ANDROID_UI_CONTRACT.is_valid(document):
            message = "the UI contract schema admits a non-hex color"
            raise AssertionError(message)

    def test_the_ui_contract_schema_refuses_each_single_field_rule(self) -> None:
        """A value one field's rule forbids is refused at load, with its path."""
        canonical = R47_ANDROID_UI_CONTRACT_PATH.read_text(encoding="utf-8")
        assert ANDROID_UI_CONTRACT.is_valid(json.loads(canonical))
        overlay = ("overlay_visual_policy",)
        hint = (*overlay, "settings_discovery_hint")
        seeds = [
            (("chrome", "lcd_windows", "native", "width"), -5),
            (("chrome", "main_menu_button", "height"), 0),
            (("logical_canvas", "width"), -1),
            ((*hint, "card", "width_ratio"), 7),
            ((*hint, "card", "width_ratio"), 0),
            ((*hint, "card", "corner_radius_dp"), 0),
            ((*hint, "fill", "alpha_base"), 256),
            ((*hint, "stroke", "alpha_delta"), -1),
            ((*hint, "pulse", "period_ms"), 0),
            ((*overlay, "touch_zone_debug", "stroke_alpha"), 300),
            ((*overlay, "settings_menu_glyph", "main_menu", "gap_dp"), 0),
            ((*overlay, "developer_performance_hud", "text", "height_ratio"), 0),
            (("coordinate_space",), "physical_canvas"),
            (("key_surface", "main_key", "draw_corner_radius"), True),
        ]
        admitted = []
        for path, value in seeds:
            document = json.loads(canonical)
            owner = document
            for key in path[:-1]:
                owner = owner[key]
            owner[path[-1]] = value
            if ANDROID_UI_CONTRACT.is_valid(document):
                admitted.append(f"{'.'.join(path)} = {value!r}")
        assert not admitted, f"the UI contract schema admits {admitted}"
        unknown = json.loads(canonical)
        unknown["chrome"]["lcd_windows"]["scaled"] = unknown["chrome"][
            "main_menu_button"
        ]
        missing = json.loads(canonical)
        del missing["label_layout"]["top_g_legend"]["vertical_lift"]
        assert not ANDROID_UI_CONTRACT.is_valid(unknown), "an unknown key is admitted"
        assert not ANDROID_UI_CONTRACT.is_valid(missing), "a missing key is admitted"

    def test_analyze_refuses_an_empty_dataset(self) -> None:
        """A dataset with no entry was analyzed for nothing."""
        if not analyze([]):
            message = "analyze passes a dataset with no entry"
            raise AssertionError(message)

    def test_analyze_refuses_a_misspelled_family_hiding_a_moved_key(self) -> None:
        """A family spelled otherwise is reported, not skipped with its errors."""
        document = _geometry()
        matrix = [e for e in _entries(document) if e["family"] == "matrix_4x4"]
        for entry in matrix:
            entry["family"] = "matrx_4x4"
        for edge in ("start", "stop"):
            value = matrix[0][edge]
            if isinstance(value, int):
                matrix[0][edge] = value + 7
        if not analyze(load_raw_entries_from_document(document)):
            message = "analyze passes a moved matrix key under a misspelled family"
            raise AssertionError(message)

    def test_analyze_refuses_a_dataset_missing_an_analyzed_family(self) -> None:
        """A family the analysis checks must be present to be checked."""
        document = _geometry()
        for table in _tables(document):
            entries = table["entries"]
            if isinstance(entries, list):
                table["entries"] = [
                    entry
                    for entry in entries
                    if isinstance(entry, dict) and entry.get("family") != "enter"
                ]
        if not analyze(load_raw_entries_from_document(document)):
            message = "analyze passes a dataset with no enter entry"
            raise AssertionError(message)


if __name__ == "__main__":
    unittest.main()
