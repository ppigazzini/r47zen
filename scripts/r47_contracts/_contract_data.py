"""Load the canonical R47 contract JSON and hold the shape each input must have.

The two hand-maintained inputs, the measured physical geometry and the Android
UI contract, are checked against a valgebra schema as they load, so a missing
key, a wrong type, or an unknown field fails once, with its path, instead of
wherever a deriver first touches it. The derived goldens load unchecked on
purpose: each is compared whole-document against a fresh re-derivation by its
own contract test, which is a stronger claim than any shape.
"""

from __future__ import annotations

import json
from typing import TYPE_CHECKING, Annotated, Final, Literal, NotRequired, TypedDict

import annotated_types as at
from valgebra import Regex, ValidationError, Validator, complement

from r47_contracts._repo_paths import (
    R47_ANDROID_UI_CONTRACT_PATH,
    R47_KEY_FONT_POLICY_CONTRACT_PATH,
    R47_KEYBOARD_LAYOUT_CONTRACT_PATH,
    R47_PHYSICAL_GEOMETRY_DATA_PATH,
)

if TYPE_CHECKING:
    from collections.abc import Mapping
    from pathlib import Path


class ContractDataError(ValueError):
    """Raised when a canonical contract JSON does not have its declared shape."""


# JSON `true` is an `int` to Python; a measurement is never a flag. A validator
# in `Annotated` metadata is the set the base is met with, so each alias below
# denotes `intersection(int, complement(bool))` and the exclusion runs in the
# Rust walk, where a `Predicate` would call back into Python per value. A
# static checker reads the base alone, which is the type the derivers hold.
_NOT_BOOL: Final = complement(bool)
type Integer = Annotated[int, _NOT_BOOL]
type Positive = Annotated[int, at.Gt(0), _NOT_BOOL]
type Number = Annotated[int | float, _NOT_BOOL]
type Name = Annotated[str, at.MinLen(1)]
type Argb = Annotated[str, Regex(r"#[0-9A-Fa-f]{8}")]
# The guide families the dataset measures: the four `validate_geometry_dataset`
# analyzes as a lattice, and the frame and LCD edges it does not. A family
# spelled otherwise is refused at load rather than skipped by the analysis.
type Family = Literal[
    "rows",
    "standard_columns",
    "matrix_4x4",
    "enter",
    "frame",
    "lcd",
]


class GeometryEntry(TypedDict, closed=True):
    """One measured guide of the physical dataset, in reference-image pixels."""

    id: Name
    label: Name
    family: Family
    start: Integer
    start_step: Integer | None
    stop: Integer
    stop_step: Integer | None
    span: Integer
    index: NotRequired[Integer]
    variant: NotRequired[Name]


class GeometryTable(TypedDict, closed=True):
    """One axis of guides; derivers address it by `id`, then by entry `id`."""

    id: Name
    label: Name
    axis: Literal["vertical", "horizontal"]
    span_kind: Literal["height", "width"]
    entries: Annotated[list[GeometryEntry], at.MinLen(1)]


class ReferenceFrame(TypedDict, closed=True):
    """The reference image the guides were measured on; it is the logical canvas."""

    label: Name
    width: Positive
    height: Positive


class MeasuredRect(TypedDict, closed=True):
    """A rectangle measured on the reference image."""

    left: Integer
    top: Integer
    width: Positive
    height: Positive


class PhysicalGeometry(TypedDict, closed=True):
    """The shape of `data/r47_physical_geometry.json`."""

    dataset: Name
    version: Positive
    description: str
    reference_frame: ReferenceFrame
    real_lcd: MeasuredRect
    tables: Annotated[list[GeometryTable], at.MinLen(1)]


PHYSICAL_GEOMETRY: Final = Validator(PhysicalGeometry)

# A measurement the contract forbids at zero or below, a share of a whole, and
# a color channel. These hold the single-field rules; a rule across fields,
# such as a minimum not above its maximum, stays a check in
# `validate_geometry_dataset`, since a type cannot spell it.
type PositiveNumber = Annotated[int | float, at.Gt(0), _NOT_BOOL]
type Ratio = Annotated[int | float, at.Gt(0), at.Le(1), _NOT_BOOL]
type Alpha = Annotated[int | float, at.Ge(0), at.Le(255), _NOT_BOOL]


class Rect(TypedDict, closed=True):
    """A rectangle on the logical canvas."""

    left: Number
    top: Number
    width: PositiveNumber
    height: PositiveNumber


class BasedOn(TypedDict, closed=True):
    """The physical dataset version the contract was derived against."""

    physical_dataset: Name
    physical_version: Positive


class LogicalCanvas(TypedDict, closed=True):
    """The canvas every contract length is measured on."""

    width: PositiveNumber
    height: PositiveNumber


class Edges(TypedDict, closed=True):
    """A trim on each side of the scaled shell."""

    left: Number
    top: Number
    right: Number
    bottom: Number


class LcdWindows(TypedDict, closed=True):
    """Where the LCD sits in each window mode."""

    native: Rect


class LcdFrameBuffer(TypedDict, closed=True):
    """The core's LCD frame buffer, in its own pixels."""

    pixel_width: Number
    pixel_height: Number


class Chrome(TypedDict, closed=True):
    """The shell around the keypad: corners, trims, the menu button, the LCD."""

    native_shell_draw_corner_radius: Number
    scaled_mode_fit_trim: Edges
    settings_strip_tap_height: Number
    main_menu_button: Rect
    lcd_windows: LcdWindows
    lcd_frame_buffer: LcdFrameBuffer
    non_softkey_view_height: Number


class MainMenuGlyph(TypedDict, closed=True):
    """The settings glyph drawn on the main-menu button."""

    tab_height_dp: PositiveNumber
    gap_dp: PositiveNumber
    bottom_inset_dp: PositiveNumber


class OnboardingGlyph(TypedDict, closed=True):
    """The settings glyph drawn in the onboarding hint."""

    tab_height_dp: PositiveNumber
    gap_dp: PositiveNumber


class SettingsMenuGlyph(TypedDict, closed=True):
    """The settings glyph's two sizes and their shared tab proportion."""

    tab_width_to_height_ratio: PositiveNumber
    main_menu: MainMenuGlyph
    onboarding_hint: OnboardingGlyph


class HintColors(TypedDict, closed=True):
    """The discovery hint's colors."""

    surface_argb: Argb
    on_surface_argb: Argb
    stroke_argb: Argb
    menu_orange_fallback_argb: Argb
    menu_blue_fallback_argb: Argb


class HintCard(TypedDict, closed=True):
    """The discovery hint card's size and spacing."""

    outer_margin_dp: PositiveNumber
    min_width_dp: PositiveNumber
    max_width_dp: PositiveNumber
    width_ratio: Ratio
    horizontal_padding_dp: PositiveNumber
    vertical_padding_dp: PositiveNumber
    corner_radius_dp: PositiveNumber
    line_spacing_dp: PositiveNumber
    glyph_text_gap_dp: PositiveNumber


class HintStroke(TypedDict, closed=True):
    """The discovery hint card's pulsing stroke."""

    width_dp: PositiveNumber
    extra_width_dp: PositiveNumber
    alpha_base: Alpha
    alpha_delta: Alpha


class HintText(TypedDict, closed=True):
    """The discovery hint's text size."""

    size_sp: PositiveNumber


class HintFill(TypedDict, closed=True):
    """The discovery hint card's pulsing fill."""

    alpha_base: Alpha
    alpha_delta: Alpha


class HintPulse(TypedDict, closed=True):
    """The discovery hint's pulse period."""

    period_ms: PositiveNumber


class DiscoveryHint(TypedDict, closed=True):
    """The settings discovery hint."""

    colors: HintColors
    card: HintCard
    stroke: HintStroke
    text: HintText
    fill: HintFill
    pulse: HintPulse


class HudText(TypedDict, closed=True):
    """The developer performance HUD's text sizing."""

    size_dp: PositiveNumber
    min_available_height_dp: PositiveNumber
    height_ratio: PositiveNumber
    min_size_dp: PositiveNumber
    max_size_dp: PositiveNumber
    min_label_width_dp: PositiveNumber
    max_label_horizontal_margin_dp: PositiveNumber
    baseline_bottom_inset_dp: PositiveNumber
    leading_inset_dp: PositiveNumber


class HudShadow(TypedDict, closed=True):
    """The developer performance HUD's text shadow."""

    radius_dp: PositiveNumber
    argb: Argb


class PerformanceHud(TypedDict, closed=True):
    """The developer performance HUD."""

    text: HudText
    shadow: HudShadow


class TouchZoneDebug(TypedDict, closed=True):
    """The touch-zone debug outline."""

    stroke_width_dp: PositiveNumber
    stroke_alpha: Alpha


class OverlayVisualPolicy(TypedDict, closed=True):
    """What the overlays draw over the keypad."""

    settings_menu_glyph: SettingsMenuGlyph
    settings_discovery_hint: DiscoveryHint
    developer_performance_hud: PerformanceHud
    touch_zone_debug: TouchZoneDebug


class MainKeySurface(TypedDict, closed=True):
    """How a main key's body is painted in its slot."""

    draw_corner_radius: Number
    painted_body_width_bonus: Number
    painted_body_height: Number
    slot_horizontal_bias: Number
    slot_vertical_bias: Number


class SoftkeySurface(TypedDict, closed=True):
    """How a softkey and its preview line are painted."""

    draw_corner_radius: Number
    preview_line_side_inset: Number
    preview_line_bottom_inset: Number
    overlay_center_right_inset: Number
    overlay_center_bottom_inset: Number


class KeyStrip(TypedDict, closed=True):
    """The strip a key keeps on its right."""

    right_strip_width: Number


class KeySurface(TypedDict, closed=True):
    """The painted key surfaces."""

    main_key: MainKeySurface
    softkey: SoftkeySurface
    standard_key: KeyStrip
    matrix_key: KeyStrip


class TextSizes(TypedDict, closed=True):
    """The primary legend's text sizes."""

    default: Number
    numeric: Number
    shifted: Number


class PrimaryLegend(TypedDict, closed=True):
    """A key's primary legend."""

    horizontal_anchor: Name
    vertical_anchor: Name
    horizontal_padding: Number
    text_sizes: TextSizes


class TopLegend(TypedDict, closed=True):
    """The f or g legend above a key."""

    horizontal_anchor: Name
    vertical_anchor: Name
    text_size: Number
    horizontal_gap: Number
    vertical_lift: Number


class LetterLegend(TypedDict, closed=True):
    """The letter legend at a key's right side."""

    horizontal_anchor: Name
    vertical_anchor: Name
    text_size: Number
    x_offset_from_main_key_body_right: Number
    y_offset_from_main_key_body_top: Number


class LabelLayout(TypedDict, closed=True):
    """Where each legend sits on a key."""

    primary_legend: PrimaryLegend
    top_f_legend: TopLegend
    top_g_legend: TopLegend
    right_side_letter_legend: LetterLegend


class TopLabelSolver(TypedDict, closed=True):
    """How far the top-label solver may shift and shrink a label."""

    max_shift_fraction: Number
    min_scale: Number
    scale_step: Number


class AndroidUiContract(TypedDict, closed=True):
    """The shape of `data/r47zen_ui_contract.json`."""

    dataset: Name
    version: Positive
    description: str
    coordinate_space: Literal["logical_canvas"]
    based_on: BasedOn
    logical_canvas: LogicalCanvas
    chrome: Chrome
    overlay_visual_policy: OverlayVisualPolicy
    key_surface: KeySurface
    label_layout: LabelLayout
    top_label_solver: TopLabelSolver


ANDROID_UI_CONTRACT: Final = Validator(AndroidUiContract)


def _load[T](schema: Validator[T], path: Path) -> T:
    try:
        return schema.load(path.read_bytes())
    except ValidationError as error:
        message = f"{path}: {error}"
        raise ContractDataError(message) from error


def load_physical_geometry(
    path: Path = R47_PHYSICAL_GEOMETRY_DATA_PATH,
) -> PhysicalGeometry:
    """Load the measured R47 physical geometry, checked against its schema."""
    return _load(PHYSICAL_GEOMETRY, path)


def load_android_ui_contract(
    path: Path = R47_ANDROID_UI_CONTRACT_PATH,
) -> AndroidUiContract:
    """Load the Android UI geometry and policy document, checked against its schema."""
    return _load(ANDROID_UI_CONTRACT, path)


def index_geometry_tables(
    geometry: PhysicalGeometry,
) -> dict[str, dict[str, GeometryEntry]]:
    """Index the guide tables by table id, then by entry id."""
    return {
        table["id"]: {entry["id"]: entry for entry in table["entries"]}
        for table in geometry["tables"]
    }


def load_contract_document(path: Path) -> dict[str, object]:
    """Load a contract JSON object without a schema.

    The geometry validator CLI takes an arbitrary dataset path, including
    historical exports whose shape predates the split UI contract, so it reads
    through here and checks the shape itself.
    """
    with path.open("r", encoding="utf-8") as handle:
        payload = json.load(handle)
    return require_mapping(payload, label="contract document")


def load_key_font_policy_contract(
    path: Path = R47_KEY_FONT_POLICY_CONTRACT_PATH,
) -> dict[str, object]:
    """Load the keypad font-policy golden; its test re-derives it whole."""
    return load_contract_document(path)


def load_keyboard_layout_contract(
    path: Path = R47_KEYBOARD_LAYOUT_CONTRACT_PATH,
) -> dict[str, object]:
    """Load the keyboard layout golden; its test re-derives it whole."""
    return load_contract_document(path)


# Narrowing accessors for a document already checked at load. They give a
# reader a typed member without a schema class per reader; a failure here means
# the schema above and the reader disagree about the document, not that the
# file is malformed.


def require_mapping(value: object, *, label: str) -> dict[str, object]:
    """Return a JSON object or raise a contract-data error."""
    if not isinstance(value, dict):
        message = f"Expected {label} to be an object, got {value!r}"
        raise ContractDataError(message)
    return {
        require_string(key, label=f"{label}.key"): nested_value
        for key, nested_value in value.items()
    }


def require_string(value: object, *, label: str) -> str:
    """Return a non-empty string or raise a contract-data error."""
    if not isinstance(value, str) or not value:
        message = f"Expected {label} to be a non-empty string, got {value!r}"
        raise ContractDataError(message)
    return value


def require_number(value: object, *, label: str) -> float:
    """Return a numeric JSON value as float or raise a contract-data error."""
    if isinstance(value, bool) or not isinstance(value, int | float):
        message = f"Expected {label} to be numeric, got {value!r}"
        raise ContractDataError(message)
    return float(value)


def mapping_member(
    mapping: Mapping[str, object],
    key: str,
    *,
    label: str,
) -> dict[str, object]:
    """Return a required mapping member from a loaded contract mapping."""
    return require_mapping(mapping.get(key), label=f"{label}.{key}")


def string_member(mapping: Mapping[str, object], key: str, *, label: str) -> str:
    """Return a required string member from a loaded contract mapping."""
    return require_string(mapping.get(key), label=f"{label}.{key}")


def number_member(mapping: Mapping[str, object], key: str, *, label: str) -> float:
    """Return a required numeric member from a loaded contract mapping."""
    return require_number(mapping.get(key), label=f"{label}.{key}")
