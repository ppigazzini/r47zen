"""Load the Android key-label geometry contract from the canonical JSON.

Run_contract_suite.sh runs it on its own before the tests, so a deriver that raises
fails the lane before the test that compares its payload with the Kotlin constants does.
"""

from __future__ import annotations

import json
import sys
from typing import TYPE_CHECKING

from r47_contracts._contract_data import (
    load_android_ui_contract,
    load_physical_geometry,
)
from r47_contracts._repo_paths import (
    R47_ANDROID_UI_CONTRACT_PATH,
    R47_PHYSICAL_GEOMETRY_DATA_PATH,
    REPO_ROOT,
)

if TYPE_CHECKING:
    from r47_contracts._contract_data import PhysicalGeometry


def _family_pitch(geometry: PhysicalGeometry, *, table_id: str, family: str) -> float:
    for table in geometry["tables"]:
        if table["id"] != table_id:
            continue
        for entry in table["entries"]:
            if entry["family"] == family and entry["start_step"] is not None:
                return float(entry["start_step"])
    message = f"Expected a pitch for {table_id}/{family}"
    raise ValueError(message)


def build_key_label_geometry_payload() -> dict[str, object]:
    """Build the key-label geometry payload used by the Kotlin contract tests."""
    geometry = load_physical_geometry()
    reference_frame = geometry["reference_frame"]
    android_app_contract = load_android_ui_contract()
    chrome_contract = android_app_contract["chrome"]
    key_surface_contract = android_app_contract["key_surface"]
    labels_contract = android_app_contract["label_layout"]
    first_label = labels_contract["primary_legend"]
    first_label_text_sizes = first_label["text_sizes"]
    second_label = labels_contract["top_f_legend"]
    third_label = labels_contract["top_g_legend"]
    fourth_label = labels_contract["right_side_letter_legend"]
    top_label_solver = android_app_contract["top_label_solver"]
    main_key_surface = key_surface_contract["main_key"]
    softkey_surface = key_surface_contract["softkey"]
    standard_key_surface = key_surface_contract["standard_key"]
    matrix_key_surface = key_surface_contract["matrix_key"]

    reference_canvas = {
        "width": float(reference_frame["width"]),
        "height": float(reference_frame["height"]),
    }
    non_softkey_view_height = float(chrome_contract["non_softkey_view_height"])
    standard_pitch = _family_pitch(
        geometry,
        table_id="horizontal_main",
        family="standard_columns",
    )
    matrix_pitch = _family_pitch(
        geometry,
        table_id="horizontal_main",
        family="matrix_4x4",
    )
    label_constants = {
        "DEFAULT_PRIMARY_LEGEND_TEXT_SIZE": float(first_label_text_sizes["default"]),
        "NUMERIC_PRIMARY_LEGEND_TEXT_SIZE": float(first_label_text_sizes["numeric"]),
        "SHIFT_STYLE_PRIMARY_LEGEND_TEXT_SIZE": float(
            first_label_text_sizes["shifted"]
        ),
        "PRIMARY_LEGEND_HORIZONTAL_PADDING": float(first_label["horizontal_padding"]),
        "TOP_F_G_LABEL_TEXT_SIZE": float(second_label["text_size"]),
        "FOURTH_LABEL_TEXT_SIZE": float(fourth_label["text_size"]),
        "TOP_F_G_LABEL_HORIZONTAL_GAP": float(second_label["horizontal_gap"]),
        "TOP_F_G_LABEL_VERTICAL_LIFT": float(second_label["vertical_lift"]),
    }
    ratio_constants = {
        "MAIN_KEY_BODY_HEIGHT_FRACTION_OF_VIEW": float(
            main_key_surface["painted_body_height"]
        )
        / non_softkey_view_height,
        "STANDARD_KEY_FOURTH_LABEL_STRIP_WIDTH_FRACTION": float(
            standard_key_surface["right_strip_width"]
        )
        / standard_pitch,
        "MATRIX_KEY_FOURTH_LABEL_STRIP_WIDTH_FRACTION": float(
            matrix_key_surface["right_strip_width"]
        )
        / matrix_pitch,
    }
    label_layers = {
        "first_label_primary": {
            "horizontal_padding": label_constants["PRIMARY_LEGEND_HORIZONTAL_PADDING"],
            "text_sizes": {
                "default": label_constants["DEFAULT_PRIMARY_LEGEND_TEXT_SIZE"],
                "numeric": label_constants["NUMERIC_PRIMARY_LEGEND_TEXT_SIZE"],
                "shifted": label_constants["SHIFT_STYLE_PRIMARY_LEGEND_TEXT_SIZE"],
            },
            "horizontal_anchor": first_label["horizontal_anchor"],
            "vertical_anchor": first_label["vertical_anchor"],
        },
        "second_label_f": {
            "text_size": label_constants["TOP_F_G_LABEL_TEXT_SIZE"],
            "shared_group_horizontal_gap": label_constants[
                "TOP_F_G_LABEL_HORIZONTAL_GAP"
            ],
            "vertical_lift": label_constants["TOP_F_G_LABEL_VERTICAL_LIFT"],
            "horizontal_anchor": second_label["horizontal_anchor"],
            "vertical_anchor": second_label["vertical_anchor"],
        },
        "third_label_g": {
            "text_size": label_constants["TOP_F_G_LABEL_TEXT_SIZE"],
            "shared_group_horizontal_gap": float(third_label["horizontal_gap"]),
            "vertical_lift": float(third_label["vertical_lift"]),
            "horizontal_anchor": third_label["horizontal_anchor"],
            "vertical_anchor": third_label["vertical_anchor"],
        },
        "fourth_label_right_side": {
            "text_size": label_constants["FOURTH_LABEL_TEXT_SIZE"],
            "x_offset_from_main_key_body_right": float(
                fourth_label["x_offset_from_main_key_body_right"]
            ),
            "y_offset_from_main_key_body_top": float(
                fourth_label["y_offset_from_main_key_body_top"]
            ),
            "standard_key_strip_width_fraction": ratio_constants[
                "STANDARD_KEY_FOURTH_LABEL_STRIP_WIDTH_FRACTION"
            ],
            "matrix_key_strip_width_fraction": ratio_constants[
                "MATRIX_KEY_FOURTH_LABEL_STRIP_WIDTH_FRACTION"
            ],
            "horizontal_anchor": fourth_label["horizontal_anchor"],
            "vertical_anchor": fourth_label["vertical_anchor"],
        },
    }

    return {
        "contract_domain": "android_app",
        "source": {
            "android_contract_path": str(
                R47_ANDROID_UI_CONTRACT_PATH.relative_to(REPO_ROOT),
            ),
            "contract_section": "label_layout",
            "geometry_path": str(
                R47_PHYSICAL_GEOMETRY_DATA_PATH.relative_to(REPO_ROOT),
            ),
        },
        "reference_canvas": reference_canvas,
        "non_softkey_view": {
            "reference_height": non_softkey_view_height,
        },
        "label_constants": label_constants,
        "label_layers": label_layers,
        "surface_constants": {
            "MAIN_KEY_DRAW_CORNER_RADIUS": float(
                main_key_surface["draw_corner_radius"]
            ),
            "SOFTKEY_DRAW_CORNER_RADIUS": float(softkey_surface["draw_corner_radius"]),
        },
        "ratio_constants": ratio_constants,
        "top_label_solver": {
            "max_shift_fraction": float(top_label_solver["max_shift_fraction"]),
            "min_scale": float(top_label_solver["min_scale"]),
            "scale_step": float(top_label_solver["scale_step"]),
        },
        "render_spec_shapes": {
            "shared_types": {
                "root": "KeyRenderSpec",
                "chrome": "KeyChromeSpec",
                "label": "LabelSpec",
                "accessibility": "AccessibilitySpec",
            },
            "main_key": {
                "body_layout": {
                    "slot_start_anchor": "parent_start",
                    "slot_end_anchor": "parent_end",
                    "width_formula": "one_minus_family_right_strip_fraction",
                    "height_ratio": ratio_constants[
                        "MAIN_KEY_BODY_HEIGHT_FRACTION_OF_VIEW"
                    ],
                    "horizontal_bias": float(main_key_surface["slot_horizontal_bias"]),
                    "vertical_bias": float(main_key_surface["slot_vertical_bias"]),
                },
                "primary_anchor": {
                    "horizontal_anchor": "main_key_body_center",
                    "vertical_anchor": "main_key_body_center",
                },
                "top_label_group": {
                    "group_formula": (
                        "body_center_minus_half_group_width_plus_center_shift"
                    ),
                    "baseline_formula": (
                        "negative_vertical_lift_plus_reference_bottom_offset"
                    ),
                    "corridor_left_anchor": "main_key_body_left",
                    "corridor_right_anchor": "main_key_body_right",
                },
                "fourth_label_anchor": {
                    "horizontal_anchor": "main_key_body_right_plus_offset",
                    "vertical_anchor": "main_key_body_top_offset",
                },
            },
            "softkey": {
                "overlay": {
                    "center_right_inset": float(
                        softkey_surface["overlay_center_right_inset"]
                    ),
                    "center_bottom_inset": float(
                        softkey_surface["overlay_center_bottom_inset"]
                    ),
                },
                "preview_line": {
                    "side_inset": float(softkey_surface["preview_line_side_inset"]),
                    "bottom_inset": float(softkey_surface["preview_line_bottom_inset"]),
                },
            },
        },
    }


def main() -> int:
    """Write the key-label geometry payload to standard output as formatted JSON."""
    json.dump(
        build_key_label_geometry_payload(),
        sys.stdout,
        indent=2,
        sort_keys=True,
    )
    sys.stdout.write("\n")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
