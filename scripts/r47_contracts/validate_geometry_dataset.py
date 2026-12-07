"""Validate the canonical R47 geometry dataset used by the Python contract suite.

It runs structural and spacing checks on the physical dataset, and validates the Android
UI contract against `R47Geometry.kt`, `R47KeypadPolicy.kt`, `CalculatorKeyView.kt`,
`SettingsMenuGlyph.kt`, and `ReplicaOverlay.kt`: the native-only
`chrome.lcd_windows.native` contract, the top-right `chrome.main_menu_button` rectangle,
the native 400 x 240 aspect-ratio lock, integer width and height for native mode, and
the rule that `chrome.lcd_windows` exposes only the native LCD window.
"""

from __future__ import annotations

import argparse
import sys
from collections import defaultdict
from dataclasses import dataclass
from itertools import pairwise
from pathlib import Path
from typing import TYPE_CHECKING, get_args

from r47_contracts._contract_data import (
    Family,
    load_android_ui_contract,
    load_contract_document,
    load_physical_geometry,
)
from r47_contracts._kotlin_consts import parse_kotlin_const_values_from_paths
from r47_contracts._kotlin_sources import kotlin_sources_declaring
from r47_contracts._repo_paths import (
    R47_ANDROID_UI_CONTRACT_PATH,
    R47_PHYSICAL_GEOMETRY_DATA_PATH,
)
from r47_contracts.derive_touch_grid import build_touch_grid_payload

if TYPE_CHECKING:
    from collections.abc import Iterable, Sequence

    from r47_contracts._contract_data import (
        AndroidUiContract,
        BasedOn,
        Chrome,
        DiscoveryHint,
        KeyStrip,
        KeySurface,
        LcdFrameBuffer,
        LcdWindows,
        LetterLegend,
        LogicalCanvas,
        MainKeySurface,
        OverlayVisualPolicy,
        PerformanceHud,
        PhysicalGeometry,
        Rect,
        SettingsMenuGlyph,
        TextSizes,
        TopLabelSolver,
        TopLegend,
        TouchZoneDebug,
    )

_MIN_SEQUENCE_LENGTH = 2
_SINGLETON_SEQUENCE_LENGTH = 1
_MATRIX_VISIBLE_COLUMN_COUNT = 4
_MATRIX_FULL_COLUMN_COUNT = 5
_SUPPORTED_FAMILIES = frozenset({"rows", "standard_columns", "matrix_4x4", "enter"})
_KNOWN_FAMILIES = frozenset(get_args(Family.__value__))
_FLOAT_TOLERANCE = 1e-6

_KOTLIN_GEOMETRY_PATH = kotlin_sources_declaring("R47ReferenceGeometry")[0]
_KOTLIN_KEYPAD_POLICY_PATH = kotlin_sources_declaring("R47KeySurfacePolicy")[0]
_KOTLIN_KEY_VIEW_PATH = kotlin_sources_declaring("CalculatorKeyView")[0]
_KOTLIN_SETTINGS_MENU_GLYPH_PATH = kotlin_sources_declaring("SettingsMenuGlyph")[0]
_KOTLIN_REPLICA_OVERLAY_PATH = kotlin_sources_declaring("ReplicaOverlay")[0]
_SIGNED_INT32_THRESHOLD = 0x80000000
_UINT32_RANGE = 0x100000000
_ALPHA_MAX = 255


class GeometryValidationError(ValueError):
    """Raised when a geometry dataset is structurally invalid."""


@dataclass(frozen=True)
class RawEntry:
    """Represent one raw geometry row from the source dataset."""

    table: str
    label: str
    family: str
    start: int | None
    start_step: int | None
    stop: int | None
    stop_step: int | None
    span: int | None


@dataclass(frozen=True)
class _FamilyAnalysisContext:
    table: str
    family: str
    entries: list[RawEntry]
    ordered: list[RawEntry]
    ordered_with_stop: list[tuple[str, int, int]]
    expected_span: int | None
    expected_start_pitch: int | None
    expected_stop_pitch: int | None
    expected_gap: int | None


@dataclass(frozen=True)
class _SplitAndroidUiContractContext:
    physical_root: PhysicalGeometry
    android_contract: AndroidUiContract
    reference_width: float
    reference_height: float
    based_on: BasedOn
    logical_canvas: LogicalCanvas
    chrome: Chrome
    key_surface: KeySurface
    lcd_windows: LcdWindows
    main_menu_button: Rect
    native_lcd_window: Rect
    lcd_frame_buffer: LcdFrameBuffer
    main_key_surface: MainKeySurface
    standard_key_surface: KeyStrip
    matrix_key_surface: KeyStrip
    first_label_text_sizes: TextSizes
    second_label: TopLegend
    third_label: TopLegend
    fourth_label: LetterLegend
    top_label_solver: TopLabelSolver
    overlay_visual_policy: OverlayVisualPolicy
    settings_menu_glyph_policy: SettingsMenuGlyph
    settings_discovery_hint_policy: DiscoveryHint
    developer_performance_hud_policy: PerformanceHud
    touch_zone_debug_policy: TouchZoneDebug
    row_height: int
    row_gap: int
    softkey_touch_row_top: int
    softkey_row_top: int
    standard_key_width: int
    standard_pitch: int
    matrix_key_width: int
    matrix_pitch: int
    standard_right_strip_width: float
    matrix_right_strip_width: float


def _family_first_start(
    entries: list[RawEntry],
    *,
    table: str,
    family: str,
) -> int:
    starts = [
        entry.start
        for entry in entries
        if entry.table == table and entry.family == family and entry.start is not None
    ]
    if not starts:
        message = f"Missing start positions for {table}/{family}"
        raise GeometryValidationError(message)
    return min(starts)


def _softkey_touch_row_top() -> int:
    touch_grid_payload = _require_mapping(
        build_touch_grid_payload(),
        label="touch_grid_payload",
    )
    logical_canvas_geometry = _require_mapping(
        touch_grid_payload["logical_canvas_geometry"],
        label="touch_grid_payload.logical_canvas_geometry",
    )
    upper = _require_mapping(
        logical_canvas_geometry["upper"],
        label="touch_grid_payload.logical_canvas_geometry.upper",
    )
    row_boundaries = _require_list(
        upper["row_boundaries"],
        label="touch_grid_payload.logical_canvas_geometry.upper.row_boundaries",
    )
    raw_boundary = row_boundaries[0]
    if isinstance(raw_boundary, bool) or not isinstance(raw_boundary, int | float):
        message = (
            "Expected touch_grid_payload.logical_canvas_geometry.upper."
            f"row_boundaries[0] to be numeric, got {raw_boundary!r}"
        )
        raise GeometryValidationError(message)
    return int(raw_boundary)


def _parse_int(value: object) -> int | None:
    if value is None:
        return None
    if isinstance(value, bool) or not isinstance(value, int):
        message = f"Expected int or null, got {value!r}"
        raise GeometryValidationError(message)
    return int(value)


def _require_mapping(value: object, *, label: str) -> dict[str, object]:
    if not isinstance(value, dict):
        message = f"Expected {label} to be an object, got {value!r}"
        raise GeometryValidationError(message)
    return {
        _require_string(key, label=f"{label}.key"): nested_value
        for key, nested_value in value.items()
    }


def _require_list(value: object, *, label: str) -> list[object]:
    if not isinstance(value, list):
        message = f"Expected {label} to be a list, got {value!r}"
        raise GeometryValidationError(message)
    return list(value)


def _require_string(value: object, *, label: str) -> str:
    if not isinstance(value, str) or not value:
        message = f"Expected {label} to be a non-empty string, got {value!r}"
        raise GeometryValidationError(message)
    return value


def _signed_argb(color: str) -> int:
    """Return `#AARRGGBB`, which the schema checked, as Kotlin's signed Int."""
    parsed = int(color[1:], 16)
    return parsed - _UINT32_RANGE if parsed >= _SIGNED_INT32_THRESHOLD else parsed


def _policy_error(label: str, message: str) -> str:
    return f"ERROR [{label}] {message}"


def load_raw_entries(data_path: Path) -> list[RawEntry]:
    """Load the raw geometry entries from a JSON dataset file."""
    root = load_contract_document(data_path)
    return load_raw_entries_from_document(root)


def load_raw_entries_from_document(root: dict[str, object]) -> list[RawEntry]:
    """Load the raw geometry entries from an already parsed JSON document."""
    tables = _require_list(root.get("tables"), label="tables")

    entries: list[RawEntry] = []
    for raw_table in tables:
        table = _require_mapping(raw_table, label="table")
        table_id = _require_string(table.get("id"), label="table.id")
        raw_entries = _require_list(table.get("entries"), label=f"{table_id}.entries")

        for raw_entry in raw_entries:
            entry = _require_mapping(raw_entry, label=f"{table_id} entry")
            label = _require_string(entry.get("label"), label=f"{table_id}.label")
            family = _require_string(
                entry.get("family"),
                label=f"{table_id}.{label}.family",
            )
            entries.append(
                RawEntry(
                    table=table_id,
                    label=label,
                    family=family,
                    start=_parse_int(entry.get("start")),
                    start_step=_parse_int(entry.get("start_step")),
                    stop=_parse_int(entry.get("stop")),
                    stop_step=_parse_int(entry.get("stop_step")),
                    span=_parse_int(entry.get("span")),
                ),
            )

    return entries


def _sorted_with_positions(entries: Iterable[RawEntry]) -> list[RawEntry]:
    # Pair each entry with its start before sorting. `RawEntry.start` is
    # `int | None`, so a `key=lambda item: item.start` reads as a possibly-None
    # sort key even though the filter has already excluded those rows; binding
    # the start inside the comprehension carries the narrowing to the key.
    positioned = [(entry.start, entry) for entry in entries if entry.start is not None]
    return [entry for _, entry in sorted(positioned, key=lambda pair: pair[0])]


def _diffs(values: list[int]) -> list[int]:
    return [current - previous for previous, current in pairwise(values)]


def _expected_single(values: list[int]) -> int | None:
    if not values:
        return None
    counts: dict[int, int] = defaultdict(int)
    for value in values:
        counts[value] += 1
    return max(counts.items(), key=lambda item: (item[1], -abs(item[0])))[0]


def analyze(entries: list[RawEntry]) -> list[str]:
    """Analyze the raw geometry rows and return any consistency errors.

    A dataset with no entry, an entry of a family outside `Family`, and a
    dataset missing a family the analysis checks are errors: each would
    otherwise be skipped, and the analysis would pass on what it never read.
    """
    if not entries:
        return ["ERROR the dataset holds no geometry entry, so nothing was analyzed"]
    grouped = _group_entries(entries)
    errors = _entry_span_errors(entries)
    errors.extend(
        f"ERROR [{entry.table}/{entry.family}] {entry.label}: "
        f"family is none of {sorted(_KNOWN_FAMILIES)}"
        for entry in entries
        if entry.family not in _KNOWN_FAMILIES
    )
    present = {entry.family for entry in entries}
    errors.extend(
        f"ERROR no {family} entry, so its analysis checked nothing"
        for family in sorted(_SUPPORTED_FAMILIES - present)
    )
    for context in _iter_family_contexts(grouped):
        errors.extend(_family_errors(context, grouped))
    return errors


def _group_entries(entries: list[RawEntry]) -> dict[tuple[str, str], list[RawEntry]]:
    grouped: dict[tuple[str, str], list[RawEntry]] = defaultdict(list)
    for entry in entries:
        grouped[(entry.table, entry.family)].append(entry)
    return grouped


def _entry_span_errors(entries: list[RawEntry]) -> list[str]:
    errors: list[str] = []
    for entry in entries:
        if entry.start is None or entry.stop is None or entry.span is None:
            continue
        actual_span = entry.stop - entry.start
        if actual_span != entry.span:
            errors.append(
                "ERROR "
                f"[{entry.table}/{entry.family}] {entry.label}: "
                f"span={entry.span}, computed stop-start={actual_span}",
            )
    return errors


def _iter_family_contexts(
    grouped: dict[tuple[str, str], list[RawEntry]],
) -> list[_FamilyAnalysisContext]:
    contexts: list[_FamilyAnalysisContext] = []
    for (table, family), family_entries in sorted(grouped.items()):
        if family not in _SUPPORTED_FAMILIES:
            continue
        contexts.append(_build_family_context(table, family, family_entries))
    return contexts


def _build_family_context(
    table: str,
    family: str,
    family_entries: list[RawEntry],
) -> _FamilyAnalysisContext:
    ordered = _sorted_with_positions(family_entries)
    ordered_with_stop = _ordered_with_stop(ordered)
    starts = [entry.start for entry in ordered if entry.start is not None]
    stops = [entry.stop for entry in ordered if entry.stop is not None]
    return _FamilyAnalysisContext(
        table=table,
        family=family,
        entries=family_entries,
        ordered=ordered,
        ordered_with_stop=ordered_with_stop,
        expected_span=_expected_single(
            [entry.span for entry in family_entries if entry.span is not None],
        ),
        expected_start_pitch=(
            _expected_single(_diffs(starts))
            if len(starts) >= _MIN_SEQUENCE_LENGTH
            else None
        ),
        expected_stop_pitch=(
            _expected_single(_diffs(stops))
            if len(stops) >= _MIN_SEQUENCE_LENGTH
            else None
        ),
        expected_gap=_expected_gap(ordered_with_stop, len(ordered)),
    )


def _ordered_with_stop(ordered: list[RawEntry]) -> list[tuple[str, int, int]]:
    return [
        (entry.label, start, stop)
        for entry in ordered
        if (start := entry.start) is not None and (stop := entry.stop) is not None
    ]


def _expected_gap(
    ordered_with_stop: list[tuple[str, int, int]],
    ordered_count: int,
) -> int | None:
    if (
        len(ordered_with_stop) < _MIN_SEQUENCE_LENGTH
        or len(ordered_with_stop) != ordered_count
    ):
        return None
    gaps = [
        next_start - current_stop
        for (_, _, current_stop), (_, next_start, _) in pairwise(ordered_with_stop)
    ]
    return _expected_single(gaps)


def _family_errors(
    context: _FamilyAnalysisContext,
    grouped: dict[tuple[str, str], list[RawEntry]],
) -> list[str]:
    errors = _expected_span_errors(context)
    errors.extend(_gap_errors(context))
    if len(context.entries) == _SINGLETON_SEQUENCE_LENGTH:
        errors.extend(_singleton_step_errors(context))
        return errors
    errors.extend(
        _pitch_errors(
            context,
            step_attribute="start_step",
            expected_pitch=context.expected_start_pitch,
        ),
    )
    errors.extend(
        _pitch_errors(
            context,
            step_attribute="stop_step",
            expected_pitch=context.expected_stop_pitch,
        ),
    )
    if context.family == "matrix_4x4":
        errors.extend(_matrix_lattice_errors(context, grouped))
    return errors


def _expected_span_errors(context: _FamilyAnalysisContext) -> list[str]:
    if context.expected_span is None:
        return []
    return [
        "ERROR "
        f"[{context.table}/{context.family}] {entry.label}: span={entry.span}, "
        f"expected {context.expected_span}"
        for entry in context.entries
        if entry.span is not None and entry.span != context.expected_span
    ]


def _gap_errors(context: _FamilyAnalysisContext) -> list[str]:
    if (
        len(context.ordered_with_stop) < _MIN_SEQUENCE_LENGTH
        or len(context.ordered_with_stop) != len(context.ordered)
        or context.expected_gap is None
    ):
        return []
    gaps = [
        next_start - current_stop
        for (_, _, current_stop), (_, next_start, _) in pairwise(
            context.ordered_with_stop,
        )
    ]
    errors: list[str] = []
    for ((left, _, _), (right, _, _)), gap in zip(
        pairwise(context.ordered_with_stop),
        gaps,
        strict=True,
    ):
        if gap != context.expected_gap:
            errors.append(
                "ERROR "
                f"[{context.table}/{context.family}] gap {left}->{right}: gap={gap}, "
                f"expected {context.expected_gap}",
            )
    return errors


def _singleton_step_errors(context: _FamilyAnalysisContext) -> list[str]:
    entry = context.entries[0]
    errors: list[str] = []
    if entry.start_step is not None:
        errors.append(
            "ERROR "
            f"[{context.table}/{context.family}] {entry.label}: unexpected "
            f"start_step={entry.start_step} for singleton geometry",
        )
    if entry.stop_step is not None:
        errors.append(
            "ERROR "
            f"[{context.table}/{context.family}] {entry.label}: unexpected "
            f"stop_step={entry.stop_step} for singleton geometry",
        )
    return errors


def _pitch_errors(
    context: _FamilyAnalysisContext,
    *,
    step_attribute: str,
    expected_pitch: int | None,
) -> list[str]:
    if expected_pitch is None:
        return []
    errors: list[str] = []
    for entry in context.entries:
        step_value = getattr(entry, step_attribute)
        if step_value is None or step_value == expected_pitch:
            continue
        errors.append(
            "ERROR "
            f"[{context.table}/{context.family}] {entry.label}: "
            f"{step_attribute}={step_value}, expected {expected_pitch}",
        )
    return errors


def _matrix_lattice_errors(
    context: _FamilyAnalysisContext,
    grouped: dict[tuple[str, str], list[RawEntry]],
) -> list[str]:
    if (
        len(context.ordered) != _MATRIX_VISIBLE_COLUMN_COUNT
        or context.expected_start_pitch is None
        or context.expected_gap is None
        or context.expected_span is None
    ):
        return []
    standard_entries = grouped.get((context.table, "standard_columns"))
    if not standard_entries:
        return []
    standard_bounds = _ordered_bounds(_sorted_with_positions(standard_entries))
    matrix_bounds = _ordered_bounds(context.ordered)
    if standard_bounds is None or matrix_bounds is None:
        return []
    errors = _matrix_span_errors(
        context.table,
        standard_bounds,
        matrix_bounds,
        context.expected_gap,
        context.expected_span,
    )
    errors.extend(
        _matrix_alignment_errors(
            context.table,
            standard_bounds,
            matrix_bounds,
            context.expected_start_pitch,
        ),
    )
    return errors


def _ordered_bounds(ordered: list[RawEntry]) -> tuple[int, int] | None:
    if not ordered:
        return None
    left = ordered[0].start
    right = ordered[-1].stop
    if left is None or right is None:
        return None
    return left, right


def _matrix_span_errors(
    table: str,
    standard_bounds: tuple[int, int],
    matrix_bounds: tuple[int, int],
    expected_gap: int,
    expected_span: int,
) -> list[str]:
    standard_left, standard_right = standard_bounds
    matrix_left, matrix_right = matrix_bounds
    visible_span = matrix_right - matrix_left
    expected_visible_span = (
        _MATRIX_VISIBLE_COLUMN_COUNT * expected_span
        + (_MATRIX_VISIBLE_COLUMN_COUNT - _SINGLETON_SEQUENCE_LENGTH) * expected_gap
    )
    standard_span = standard_right - standard_left
    expected_full_span = (
        _MATRIX_FULL_COLUMN_COUNT * expected_span
        + (_MATRIX_FULL_COLUMN_COUNT - _SINGLETON_SEQUENCE_LENGTH) * expected_gap
    )

    errors: list[str] = []
    if visible_span != expected_visible_span:
        errors.append(
            "ERROR "
            f"[{table}/matrix_4x4] visible span={visible_span}, expected "
            f"{expected_visible_span} for a 4-column slice",
        )
    if standard_span != expected_full_span:
        errors.append(
            "ERROR "
            f"[{table}/matrix_4x4] virtual 4x5 span={expected_full_span}, "
            f"standard envelope span={standard_span}",
        )
    return errors


def _matrix_alignment_errors(
    table: str,
    standard_bounds: tuple[int, int],
    matrix_bounds: tuple[int, int],
    expected_pitch: int,
) -> list[str]:
    standard_left, standard_right = standard_bounds
    matrix_left, matrix_right = matrix_bounds
    left_aligned = matrix_left == standard_left
    right_aligned = matrix_right == standard_right
    if left_aligned == right_aligned:
        return [
            (
                "ERROR "
                f"[{table}/matrix_4x4] expected the visible 4x4 slice to align "
                "to exactly one side of the virtual 4x5 lattice"
            ),
        ]
    if table == "horizontal_main" and not right_aligned:
        return [
            (
                "ERROR "
                f"[{table}/matrix_4x4] expected the main table to omit the "
                "leftmost 4x5 slot and stay right-aligned"
            ),
        ]
    if table == "horizontal_symmetry" and not left_aligned:
        return [
            (
                "ERROR "
                f"[{table}/matrix_4x4] expected the symmetry table to omit the "
                "rightmost 4x5 slot and stay left-aligned"
            ),
        ]
    if left_aligned:
        return _matrix_edge_errors(
            table=table,
            actual=matrix_right + expected_pitch,
            expected=standard_right,
            side_label="right",
        )
    return _matrix_edge_errors(
        table=table,
        actual=matrix_left - expected_pitch,
        expected=standard_left,
        side_label="left",
    )


def _matrix_edge_errors(
    *,
    table: str,
    actual: int,
    expected: int,
    side_label: str,
) -> list[str]:
    if actual == expected:
        return []
    return [
        (
            "ERROR "
            f"[{table}/matrix_4x4] {side_label}-omitted 4x5 lattice "
            f"{('starts' if side_label == 'left' else 'ends')} at {actual}, "
            f"expected {expected}"
        ),
    ]


def _family_metrics(
    entries: list[RawEntry],
    *,
    table: str,
    family: str,
) -> tuple[int, int]:
    matching = [
        entry for entry in entries if entry.table == table and entry.family == family
    ]
    if not matching:
        message = f"Missing {table}/{family} entries"
        raise GeometryValidationError(message)

    span = next((entry.span for entry in matching if entry.span is not None), None)
    pitch = next(
        (entry.start_step for entry in matching if entry.start_step is not None),
        None,
    )
    if span is None or pitch is None:
        message = f"Missing span or pitch for {table}/{family}"
        raise GeometryValidationError(message)
    return span, pitch


def _build_split_android_ui_contract_context(
    physical_root: PhysicalGeometry,
    android_contract: AndroidUiContract,
    entries: list[RawEntry],
) -> _SplitAndroidUiContractContext:
    chrome = android_contract["chrome"]
    key_surface = android_contract["key_surface"]
    overlay = android_contract["overlay_visual_policy"]
    label_layout = android_contract["label_layout"]
    row_height, row_pitch = _family_metrics(
        entries,
        table="vertical_main",
        family="rows",
    )
    standard_key_width, standard_pitch = _family_metrics(
        entries,
        table="horizontal_main",
        family="standard_columns",
    )
    matrix_key_width, matrix_pitch = _family_metrics(
        entries,
        table="horizontal_main",
        family="matrix_4x4",
    )
    return _SplitAndroidUiContractContext(
        physical_root=physical_root,
        android_contract=android_contract,
        reference_width=float(physical_root["reference_frame"]["width"]),
        reference_height=float(physical_root["reference_frame"]["height"]),
        based_on=android_contract["based_on"],
        logical_canvas=android_contract["logical_canvas"],
        chrome=chrome,
        key_surface=key_surface,
        lcd_windows=chrome["lcd_windows"],
        main_menu_button=chrome["main_menu_button"],
        native_lcd_window=chrome["lcd_windows"]["native"],
        lcd_frame_buffer=chrome["lcd_frame_buffer"],
        main_key_surface=key_surface["main_key"],
        standard_key_surface=key_surface["standard_key"],
        matrix_key_surface=key_surface["matrix_key"],
        first_label_text_sizes=label_layout["primary_legend"]["text_sizes"],
        second_label=label_layout["top_f_legend"],
        third_label=label_layout["top_g_legend"],
        fourth_label=label_layout["right_side_letter_legend"],
        top_label_solver=android_contract["top_label_solver"],
        overlay_visual_policy=overlay,
        settings_menu_glyph_policy=overlay["settings_menu_glyph"],
        settings_discovery_hint_policy=overlay["settings_discovery_hint"],
        developer_performance_hud_policy=overlay["developer_performance_hud"],
        touch_zone_debug_policy=overlay["touch_zone_debug"],
        row_height=row_height,
        row_gap=row_pitch - row_height,
        softkey_touch_row_top=_softkey_touch_row_top(),
        softkey_row_top=_family_first_start(
            entries,
            table="vertical_main",
            family="rows",
        ),
        standard_key_width=standard_key_width,
        standard_pitch=standard_pitch,
        matrix_key_width=matrix_key_width,
        matrix_pitch=matrix_pitch,
        standard_right_strip_width=float(
            key_surface["standard_key"]["right_strip_width"]
        ),
        matrix_right_strip_width=float(key_surface["matrix_key"]["right_strip_width"]),
    )


def _split_android_ui_metadata_errors(
    context: _SplitAndroidUiContractContext,
) -> list[str]:
    errors: list[str] = []
    if context.based_on["physical_dataset"] != context.physical_root["dataset"]:
        errors.append(
            (
                "ERROR [android_ui_contract.based_on] physical_dataset must "
                "match the physical dataset name"
            ),
        )

    if float(context.based_on["physical_version"]) != float(
        context.physical_root["version"]
    ):
        errors.append(
            (
                "ERROR [android_ui_contract.based_on] physical_version must "
                "match the physical dataset version"
            ),
        )

    if (
        float(context.logical_canvas["width"]) != context.reference_width
        or float(context.logical_canvas["height"]) != context.reference_height
    ):
        errors.append(
            (
                "ERROR [android_ui_contract.logical_canvas] logical canvas "
                "must match the physical reference frame"
            ),
        )

    return errors


def _split_android_ui_layout_errors(
    context: _SplitAndroidUiContractContext,
) -> list[str]:
    settings_strip_tap_height = float(context.chrome["settings_strip_tap_height"])
    lcd_frame_buffer_width = float(context.lcd_frame_buffer["pixel_width"])
    lcd_frame_buffer_height = float(context.lcd_frame_buffer["pixel_height"])
    errors: list[str] = []
    if sorted(context.lcd_windows) != ["native"]:
        errors.append(
            (
                "ERROR [android_ui_contract.chrome.lcd_windows] must expose only "
                "the native LCD window"
            ),
        )

    errors.extend(
        _lcd_window_mode_errors(
            mode_name="native",
            rect=context.native_lcd_window,
            settings_strip_tap_height=settings_strip_tap_height,
            reference_width=context.reference_width,
        ),
    )

    errors.extend(
        _native_lcd_window_layout_errors(
            context,
            frame_buffer_aspect_ratio=(
                lcd_frame_buffer_width / lcd_frame_buffer_height
            ),
        ),
    )

    errors.extend(
        _main_menu_button_layout_errors(
            rect=context.main_menu_button,
            native_lcd_window=context.native_lcd_window,
            settings_strip_tap_height=settings_strip_tap_height,
        ),
    )

    if float(context.main_key_surface["painted_body_height"]) != context.row_height:
        errors.append(
            (
                "ERROR [android_ui_contract.key_surface.main_key] "
                "painted_body_height must match the measured row height"
            ),
        )

    if (
        context.standard_key_width + context.standard_right_strip_width
        != context.standard_pitch
    ):
        errors.append(
            (
                "ERROR [android_ui_contract.key_surface.standard_key] "
                "right_strip_width plus measured key width must equal the "
                "standard pitch"
            ),
        )

    if (
        context.matrix_key_width + context.matrix_right_strip_width
        != context.matrix_pitch
    ):
        errors.append(
            (
                "ERROR [android_ui_contract.key_surface.matrix_key] "
                "right_strip_width plus measured key width must equal the "
                "matrix pitch"
            ),
        )

    if float(context.second_label["text_size"]) != float(
        context.third_label["text_size"]
    ):
        errors.append(
            (
                "ERROR [android_ui_contract.label_layout] top_f_legend and "
                "top_g_legend must share one text size"
            ),
        )

    if float(context.second_label["horizontal_gap"]) != float(
        context.third_label["horizontal_gap"]
    ):
        errors.append(
            (
                "ERROR [android_ui_contract.label_layout] top_f_legend and "
                "top_g_legend must share one horizontal gap"
            ),
        )

    if float(context.second_label["vertical_lift"]) != float(
        context.third_label["vertical_lift"]
    ):
        errors.append(
            (
                "ERROR [android_ui_contract.label_layout] top_f_legend and "
                "top_g_legend must share one vertical lift"
            ),
        )

    return errors


def _lcd_window_mode_errors(
    *,
    mode_name: str,
    rect: Rect,
    settings_strip_tap_height: float,
    reference_width: float,
) -> list[str]:
    errors: list[str] = []
    rect_top = float(rect["top"])
    if rect_top != settings_strip_tap_height:
        errors.append(
            (
                "ERROR [android_ui_contract.chrome] "
                f"lcd_windows.{mode_name}.top must equal "
                "settings_strip_tap_height"
            ),
        )

    lcd_window_left = float(rect["left"])
    lcd_window_width = float(rect["width"])
    centered_width = (2.0 * lcd_window_left) + lcd_window_width
    if abs(centered_width - reference_width) > _FLOAT_TOLERANCE:
        errors.append(
            (
                "ERROR [android_ui_contract.chrome] "
                f"lcd_windows.{mode_name} must stay horizontally centered "
                "in the logical canvas"
            ),
        )
    return errors


def _native_lcd_window_layout_errors(
    context: _SplitAndroidUiContractContext,
    *,
    frame_buffer_aspect_ratio: float,
) -> list[str]:
    native_lcd_window_top = float(context.native_lcd_window["top"])
    native_lcd_window_height = float(context.native_lcd_window["height"])
    native_lcd_window_width = float(context.native_lcd_window["width"])
    errors: list[str] = []
    if abs(native_lcd_window_width - round(native_lcd_window_width)) > _FLOAT_TOLERANCE:
        errors.append(
            (
                "ERROR [android_ui_contract.chrome.lcd_windows.native] width must "
                "be an integer so native mode uses an exact centered 5:3 frame"
            ),
        )

    if (
        abs(native_lcd_window_height - round(native_lcd_window_height))
        > _FLOAT_TOLERANCE
    ):
        errors.append(
            (
                "ERROR [android_ui_contract.chrome.lcd_windows.native] height must "
                "be an integer so native mode uses an exact centered 5:3 frame"
            ),
        )

    native_lcd_aspect_ratio = native_lcd_window_width / native_lcd_window_height
    if abs(native_lcd_aspect_ratio - frame_buffer_aspect_ratio) > _FLOAT_TOLERANCE:
        errors.append(
            (
                "ERROR [android_ui_contract.chrome.lcd_windows.native] width and "
                "height must preserve the 400x240 frame-buffer aspect ratio"
            ),
        )

    if (
        abs(
            (native_lcd_window_top + native_lcd_window_height)
            - context.softkey_touch_row_top,
        )
        > _FLOAT_TOLERANCE
    ):
        errors.append(
            (
                "ERROR [android_ui_contract.chrome.lcd_windows.native] bottom edge "
                "must align with the first softkey touch-zone row boundary"
            ),
        )
    return errors


def _main_menu_button_layout_errors(
    *,
    rect: Rect,
    native_lcd_window: Rect,
    settings_strip_tap_height: float,
) -> list[str]:
    menu_top = float(rect["top"])
    menu_left = float(rect["left"])
    menu_width = float(rect["width"])
    menu_height = float(rect["height"])
    native_left = float(native_lcd_window["left"])
    native_top = float(native_lcd_window["top"])
    native_width = float(native_lcd_window["width"])
    errors: list[str] = []
    if abs(menu_top) > _FLOAT_TOLERANCE:
        errors.append(
            (
                "ERROR [android_ui_contract.chrome.main_menu_button] top must "
                "stay at the shell top"
            ),
        )

    if abs(menu_height - settings_strip_tap_height) > _FLOAT_TOLERANCE:
        errors.append(
            (
                "ERROR [android_ui_contract.chrome.main_menu_button] height must "
                "match settings_strip_tap_height"
            ),
        )

    if abs((menu_top + menu_height) - native_top) > _FLOAT_TOLERANCE:
        errors.append(
            (
                "ERROR [android_ui_contract.chrome.main_menu_button] bottom must "
                "align with lcd_windows.native.top"
            ),
        )

    if abs((menu_left + menu_width) - (native_left + native_width)) > _FLOAT_TOLERANCE:
        errors.append(
            (
                "ERROR [android_ui_contract.chrome.main_menu_button] right edge "
                "must align with lcd_windows.native.right"
            ),
        )

    if menu_left < native_left - _FLOAT_TOLERANCE:
        errors.append(
            (
                "ERROR [android_ui_contract.chrome.main_menu_button] left edge "
                "must stay inside the native LCD span"
            ),
        )

    return errors


def _split_android_ui_visual_policy_errors(
    context: _SplitAndroidUiContractContext,
) -> list[str]:
    """Check the overlay rules that span fields; the schema holds each field's own."""
    label = "android_ui_contract.overlay_visual_policy"
    overlay = context.android_contract["overlay_visual_policy"]
    glyph = overlay["settings_menu_glyph"]
    hint = overlay["settings_discovery_hint"]
    card = hint["card"]
    hud_text = overlay["developer_performance_hud"]["text"]
    errors: list[str] = []
    if glyph["onboarding_hint"]["tab_height_dp"] <= glyph["main_menu"]["tab_height_dp"]:
        errors.append(
            _policy_error(
                f"{label}.settings_menu_glyph.onboarding_hint",
                "tab_height_dp must exceed the main-menu glyph height",
            ),
        )
    if card["min_width_dp"] > card["max_width_dp"]:
        errors.append(
            _policy_error(
                f"{label}.settings_discovery_hint.card",
                "min_width_dp must not exceed max_width_dp",
            ),
        )
    for part, alpha in (("fill", hint["fill"]), ("stroke", hint["stroke"])):
        if alpha["alpha_base"] + alpha["alpha_delta"] > _ALPHA_MAX:
            errors.append(
                _policy_error(
                    f"{label}.settings_discovery_hint.{part}",
                    f"alpha_base + alpha_delta must not exceed {_ALPHA_MAX}",
                ),
            )
    if hud_text["min_size_dp"] > hud_text["max_size_dp"]:
        errors.append(
            _policy_error(
                f"{label}.developer_performance_hud.text",
                "min_size_dp must not exceed max_size_dp",
            ),
        )
    return errors


def _split_android_ui_constant_errors(
    context: _SplitAndroidUiContractContext,
) -> list[str]:
    geometry_consts = parse_kotlin_const_values_from_paths([_KOTLIN_GEOMETRY_PATH])
    key_view_consts = parse_kotlin_const_values_from_paths(
        [
            _KOTLIN_GEOMETRY_PATH,
            _KOTLIN_KEYPAD_POLICY_PATH,
            _KOTLIN_KEY_VIEW_PATH,
        ],
    )
    errors = _const_mismatch_errors(
        geometry_consts,
        (
            (
                "NATIVE_SHELL_DRAW_CORNER_RADIUS",
                float(context.chrome["native_shell_draw_corner_radius"]),
            ),
            (
                "TOP_BEZEL_SETTINGS_TAP_HEIGHT",
                float(context.chrome["settings_strip_tap_height"]),
            ),
            (
                "NON_SOFTKEY_VIEW_HEIGHT",
                float(context.chrome["non_softkey_view_height"]),
            ),
            (
                "NATIVE_LCD_WINDOW_LEFT",
                float(context.native_lcd_window["left"]),
            ),
            (
                "NATIVE_LCD_WINDOW_TOP",
                float(context.native_lcd_window["top"]),
            ),
            (
                "NATIVE_LCD_WINDOW_WIDTH",
                float(context.native_lcd_window["width"]),
            ),
            (
                "NATIVE_LCD_WINDOW_HEIGHT",
                float(context.native_lcd_window["height"]),
            ),
            (
                "MAIN_MENU_BUTTON_LEFT",
                float(context.main_menu_button["left"]),
            ),
            (
                "MAIN_MENU_BUTTON_TOP",
                float(context.main_menu_button["top"]),
            ),
            (
                "MAIN_MENU_BUTTON_WIDTH",
                float(context.main_menu_button["width"]),
            ),
            (
                "MAIN_MENU_BUTTON_HEIGHT",
                float(context.main_menu_button["height"]),
            ),
            (
                "PIXEL_WIDTH",
                float(context.lcd_frame_buffer["pixel_width"]),
            ),
            (
                "PIXEL_HEIGHT",
                float(context.lcd_frame_buffer["pixel_height"]),
            ),
        ),
        kotlin_label="R47Geometry.kt",
    )
    errors.extend(
        _const_mismatch_errors(
            key_view_consts,
            (
                (
                    "MAIN_KEY_DRAW_CORNER_RADIUS",
                    float(context.main_key_surface["draw_corner_radius"]),
                ),
                (
                    "SOFTKEY_DRAW_CORNER_RADIUS",
                    float(context.key_surface["softkey"]["draw_corner_radius"]),
                ),
                (
                    "MAIN_KEY_BODY_OPTICAL_WIDTH_DELTA",
                    float(context.main_key_surface["painted_body_width_bonus"]),
                ),
                (
                    "DEFAULT_PRIMARY_LEGEND_TEXT_SIZE",
                    float(context.first_label_text_sizes["default"]),
                ),
                (
                    "NUMERIC_PRIMARY_LEGEND_TEXT_SIZE",
                    float(context.first_label_text_sizes["numeric"]),
                ),
                (
                    "SHIFT_STYLE_PRIMARY_LEGEND_TEXT_SIZE",
                    float(context.first_label_text_sizes["shifted"]),
                ),
                (
                    "TOP_F_G_LABEL_TEXT_SIZE",
                    float(context.second_label["text_size"]),
                ),
                (
                    "TOP_F_G_LABEL_HORIZONTAL_GAP",
                    float(context.second_label["horizontal_gap"]),
                ),
                (
                    "TOP_F_G_LABEL_VERTICAL_LIFT",
                    float(context.second_label["vertical_lift"]),
                ),
                (
                    "FOURTH_LABEL_TEXT_SIZE",
                    float(context.fourth_label["text_size"]),
                ),
                (
                    "FOURTH_LABEL_X_OFFSET_FROM_MAIN_KEY_BODY_RIGHT",
                    float(context.fourth_label["x_offset_from_main_key_body_right"]),
                ),
                (
                    "FOURTH_LABEL_Y_OFFSET_FROM_MAIN_KEY_BODY_TOP",
                    float(context.fourth_label["y_offset_from_main_key_body_top"]),
                ),
                (
                    "TOP_F_G_LABEL_MAX_SHIFT_FRACTION",
                    float(context.top_label_solver["max_shift_fraction"]),
                ),
                (
                    "TOP_F_G_LABEL_MIN_SCALE",
                    float(context.top_label_solver["min_scale"]),
                ),
                (
                    "TOP_F_G_LABEL_SCALE_STEP",
                    float(context.top_label_solver["scale_step"]),
                ),
                (
                    "MAIN_KEY_BODY_HEIGHT_FRACTION_OF_VIEW",
                    float(context.main_key_surface["painted_body_height"])
                    / float(context.chrome["non_softkey_view_height"]),
                ),
                (
                    "STANDARD_KEY_FOURTH_LABEL_STRIP_WIDTH_FRACTION",
                    context.standard_right_strip_width / context.standard_pitch,
                ),
                (
                    "MATRIX_KEY_FOURTH_LABEL_STRIP_WIDTH_FRACTION",
                    context.matrix_right_strip_width / context.matrix_pitch,
                ),
            ),
            kotlin_label="CalculatorKeyView.kt",
        ),
    )
    settings_menu_glyph = context.settings_menu_glyph_policy
    settings_menu_main = settings_menu_glyph["main_menu"]
    settings_menu_onboarding = settings_menu_glyph["onboarding_hint"]
    settings_discovery_hint = context.settings_discovery_hint_policy
    settings_discovery_hint_colors = settings_discovery_hint["colors"]
    settings_discovery_hint_card = settings_discovery_hint["card"]
    settings_discovery_hint_stroke = settings_discovery_hint["stroke"]
    settings_discovery_hint_text = settings_discovery_hint["text"]
    settings_discovery_hint_fill = settings_discovery_hint["fill"]
    settings_discovery_hint_pulse = settings_discovery_hint["pulse"]
    developer_performance_hud = context.developer_performance_hud_policy
    developer_performance_hud_text = developer_performance_hud["text"]
    developer_performance_hud_shadow = developer_performance_hud["shadow"]
    touch_zone_debug = context.touch_zone_debug_policy
    overlay_visual_consts = parse_kotlin_const_values_from_paths(
        [
            _KOTLIN_SETTINGS_MENU_GLYPH_PATH,
            _KOTLIN_REPLICA_OVERLAY_PATH,
        ],
    )
    errors.extend(
        _const_mismatch_errors(
            overlay_visual_consts,
            (
                (
                    "TAB_WIDTH_TO_HEIGHT_RATIO",
                    float(settings_menu_glyph["tab_width_to_height_ratio"]),
                ),
                (
                    "MAIN_MENU_TAB_HEIGHT_DP",
                    float(settings_menu_main["tab_height_dp"]),
                ),
                (
                    "MAIN_MENU_GAP_DP",
                    float(settings_menu_main["gap_dp"]),
                ),
                (
                    "MAIN_MENU_BOTTOM_INSET_DP",
                    float(settings_menu_main["bottom_inset_dp"]),
                ),
                (
                    "ONBOARDING_TAB_HEIGHT_DP",
                    float(settings_menu_onboarding["tab_height_dp"]),
                ),
                (
                    "ONBOARDING_GAP_DP",
                    float(settings_menu_onboarding["gap_dp"]),
                ),
                (
                    "SURFACE_COLOR_ARGB",
                    _signed_argb(settings_discovery_hint_colors["surface_argb"]),
                ),
                (
                    "ON_SURFACE_COLOR_ARGB",
                    _signed_argb(settings_discovery_hint_colors["on_surface_argb"]),
                ),
                (
                    "STROKE_COLOR_ARGB",
                    _signed_argb(settings_discovery_hint_colors["stroke_argb"]),
                ),
                (
                    "MENU_ORANGE_FALLBACK_COLOR_ARGB",
                    _signed_argb(
                        settings_discovery_hint_colors["menu_orange_fallback_argb"]
                    ),
                ),
                (
                    "MENU_BLUE_FALLBACK_COLOR_ARGB",
                    _signed_argb(
                        settings_discovery_hint_colors["menu_blue_fallback_argb"]
                    ),
                ),
                (
                    "CARD_OUTER_MARGIN_DP",
                    float(settings_discovery_hint_card["outer_margin_dp"]),
                ),
                (
                    "CARD_MIN_WIDTH_DP",
                    float(settings_discovery_hint_card["min_width_dp"]),
                ),
                (
                    "CARD_MAX_WIDTH_DP",
                    float(settings_discovery_hint_card["max_width_dp"]),
                ),
                (
                    "CARD_WIDTH_RATIO",
                    float(settings_discovery_hint_card["width_ratio"]),
                ),
                (
                    "CARD_HORIZONTAL_PADDING_DP",
                    float(settings_discovery_hint_card["horizontal_padding_dp"]),
                ),
                (
                    "CARD_VERTICAL_PADDING_DP",
                    float(settings_discovery_hint_card["vertical_padding_dp"]),
                ),
                (
                    "CARD_CORNER_RADIUS_DP",
                    float(settings_discovery_hint_card["corner_radius_dp"]),
                ),
                (
                    "CARD_LINE_SPACING_DP",
                    float(settings_discovery_hint_card["line_spacing_dp"]),
                ),
                (
                    "CARD_GLYPH_TEXT_GAP_DP",
                    float(settings_discovery_hint_card["glyph_text_gap_dp"]),
                ),
                (
                    "CARD_STROKE_WIDTH_DP",
                    float(settings_discovery_hint_stroke["width_dp"]),
                ),
                (
                    "CARD_STROKE_EXTRA_WIDTH_DP",
                    float(settings_discovery_hint_stroke["extra_width_dp"]),
                ),
                (
                    "INFO_TEXT_SIZE_SP",
                    float(settings_discovery_hint_text["size_sp"]),
                ),
                (
                    "FILL_ALPHA_BASE",
                    float(settings_discovery_hint_fill["alpha_base"]),
                ),
                (
                    "FILL_ALPHA_DELTA",
                    float(settings_discovery_hint_fill["alpha_delta"]),
                ),
                (
                    "CARD_STROKE_ALPHA_BASE",
                    float(settings_discovery_hint_stroke["alpha_base"]),
                ),
                (
                    "CARD_STROKE_ALPHA_DELTA",
                    float(settings_discovery_hint_stroke["alpha_delta"]),
                ),
                (
                    "PULSE_PERIOD_MS",
                    float(settings_discovery_hint_pulse["period_ms"]),
                ),
                (
                    "TEXT_SIZE_DP",
                    float(developer_performance_hud_text["size_dp"]),
                ),
                (
                    "MIN_AVAILABLE_HEIGHT_DP",
                    float(developer_performance_hud_text["min_available_height_dp"]),
                ),
                (
                    "TEXT_HEIGHT_RATIO",
                    float(developer_performance_hud_text["height_ratio"]),
                ),
                (
                    "MIN_TEXT_SIZE_DP",
                    float(developer_performance_hud_text["min_size_dp"]),
                ),
                (
                    "MAX_TEXT_SIZE_DP",
                    float(developer_performance_hud_text["max_size_dp"]),
                ),
                (
                    "MIN_LABEL_WIDTH_DP",
                    float(developer_performance_hud_text["min_label_width_dp"]),
                ),
                (
                    "MAX_LABEL_HORIZONTAL_MARGIN_DP",
                    float(
                        developer_performance_hud_text["max_label_horizontal_margin_dp"]
                    ),
                ),
                (
                    "BASELINE_BOTTOM_INSET_DP",
                    float(developer_performance_hud_text["baseline_bottom_inset_dp"]),
                ),
                (
                    "LEADING_INSET_DP",
                    float(developer_performance_hud_text["leading_inset_dp"]),
                ),
                (
                    "SHADOW_RADIUS_DP",
                    float(developer_performance_hud_shadow["radius_dp"]),
                ),
                (
                    "SHADOW_COLOR_ARGB",
                    _signed_argb(developer_performance_hud_shadow["argb"]),
                ),
                (
                    "ZONE_STROKE_WIDTH_DP",
                    float(touch_zone_debug["stroke_width_dp"]),
                ),
                (
                    "STROKE_ALPHA",
                    float(touch_zone_debug["stroke_alpha"]),
                ),
            ),
            kotlin_label="SettingsMenuGlyph.kt / ReplicaOverlay.kt",
        ),
    )
    return errors


def _split_android_ui_contract_errors(
    physical_root: PhysicalGeometry,
    android_contract: AndroidUiContract,
    entries: list[RawEntry],
) -> list[str]:
    context = _build_split_android_ui_contract_context(
        physical_root,
        android_contract,
        entries,
    )
    errors = _split_android_ui_metadata_errors(context)
    errors.extend(_split_android_ui_layout_errors(context))
    errors.extend(_split_android_ui_visual_policy_errors(context))
    errors.extend(_split_android_ui_constant_errors(context))
    return errors


def _const_mismatch_errors(
    kotlin_values: dict[str, float],
    expected_items: tuple[tuple[str, float], ...],
    *,
    kotlin_label: str,
) -> list[str]:
    errors: list[str] = []
    for constant_name, expected_value in expected_items:
        actual_value = kotlin_values.get(constant_name)
        if actual_value is None:
            errors.append(
                f"ERROR [{kotlin_label}] missing Kotlin constant {constant_name}",
            )
            continue
        if abs(actual_value - expected_value) > _FLOAT_TOLERANCE:
            errors.append(
                "ERROR "
                f"[{kotlin_label}] {constant_name}={actual_value}, "
                f"expected {expected_value}",
            )
    return errors


def build_summary(entries: list[RawEntry]) -> list[str]:
    """Build the human-readable summary printed before any errors."""
    families = sorted({entry.family for entry in entries})
    return [
        "Geometry consistency report",
        "",
        f"Parsed entries: {len(entries)}",
        f"Families seen: {', '.join(families)}",
        "",
    ]


def run_cli(
    *,
    argv: Sequence[str] | None = None,
    description: str,
    data_help: str,
    default_data_path: Path | None,
) -> int:
    """Run the geometry-validator CLI with an optional default dataset path."""
    parser = argparse.ArgumentParser(description=description)
    if default_data_path is None:
        parser.add_argument(
            "data",
            type=Path,
            help=data_help,
        )
    else:
        parser.add_argument(
            "data",
            nargs="?",
            default=default_data_path,
            type=Path,
            help=data_help,
        )
    args = parser.parse_args(argv)

    root = load_contract_document(args.data)
    entries = load_raw_entries_from_document(root)
    errors = analyze(entries)
    if args.data.resolve() == R47_PHYSICAL_GEOMETRY_DATA_PATH.resolve():
        errors.extend(
            _split_android_ui_contract_errors(
                load_physical_geometry(),
                load_android_ui_contract(R47_ANDROID_UI_CONTRACT_PATH),
                entries,
            ),
        )

    _write_lines(build_summary(entries))

    if errors:
        _write_lines(["Detected data issues:"])
        _write_lines([f"- {line}" for line in errors])
        return 1

    _write_lines(["No geometry consistency errors found."])
    return 0


def _write_lines(lines: Iterable[str]) -> None:
    for line in lines:
        sys.stdout.write(f"{line}\n")


def main(argv: Sequence[str] | None = None) -> int:
    """Validate the canonical checked-in R47 geometry dataset."""
    return run_cli(
        argv=argv,
        description=(
            "Validate the canonical R47 keypad geometry data recorded in "
            "scripts/r47_contracts/data/r47_physical_geometry.json"
        ),
        data_help="Path to the geometry data JSON file",
        default_data_path=R47_PHYSICAL_GEOMETRY_DATA_PATH,
    )


if __name__ == "__main__":
    raise SystemExit(main())
