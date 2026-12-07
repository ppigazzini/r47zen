"""Lock Kotlin key-label constants to the Python key-label geometry payload."""

import unittest
from typing import Final

import pytest

from r47_contracts._kotlin_consts import parse_kotlin_const_values_from_paths
from r47_contracts._kotlin_sources import kotlin_sources_declaring
from r47_contracts.derive_key_label_geometry import build_key_label_geometry_payload

_KOTLIN_KEY_VIEW_PATH = kotlin_sources_declaring("CalculatorKeyView")[0]
_KOTLIN_MAIN_KEY_SPEC_BUILDER_PATH = kotlin_sources_declaring("MainKeySpecBuilder")[0]
_KOTLIN_MAIN_KEY_FRAME_PATH = kotlin_sources_declaring("MainKeyFrame")[0]
_KOTLIN_KEY_RENDER_SPEC_PATH = kotlin_sources_declaring("KeyRenderSpec")[0]
_KOTLIN_KEY_RENDER_PAINTER_PATH = kotlin_sources_declaring("KeyRenderPainter")[0]
_KOTLIN_SOFTKEY_PAINTER_PATH = kotlin_sources_declaring("CalculatorSoftkeyPainter")[0]
_KOTLIN_SOFTKEY_MARKS_PATH = kotlin_sources_declaring("SoftkeyMarks")[0]
_KOTLIN_GEOMETRY_PATH = kotlin_sources_declaring("R47ReferenceGeometry")[0]
_KOTLIN_KEYPAD_POLICY_PATH = kotlin_sources_declaring("R47KeySurfacePolicy")[0]
_KOTLIN_KEY_VISUAL_POLICY_PATH = kotlin_sources_declaring("KeyVisualPolicy")[0]


def _require_mapping(value: object, *, name: str) -> dict[str, object]:
    if not isinstance(value, dict):
        message = f"Expected {name} to be a dict, got {type(value).__name__}"
        raise TypeError(message)
    return {
        key: nested_value for key, nested_value in value.items() if isinstance(key, str)
    }


def _require_number(value: object, *, name: str) -> float:
    if isinstance(value, bool) or not isinstance(value, int | float):
        message = f"Expected {name} to be numeric, got {type(value).__name__}"
        raise TypeError(message)
    return float(value)


# The tolerance every float comparison here allows, absolute and inclusive.
TOLERANCE: Final = 1e-6


class KeyLabelGeometryContractTest(unittest.TestCase):
    """Verify that Kotlin label and surface constants match the Python payload."""

    @classmethod
    def setUpClass(cls) -> None:
        """Load the shared payload and Kotlin constants once for the module."""
        cls.payload: dict[str, object] = build_key_label_geometry_payload()
        cls.key_view_source = _KOTLIN_KEY_VIEW_PATH.read_text(encoding="utf-8")
        cls.spec_builder_source = _KOTLIN_MAIN_KEY_SPEC_BUILDER_PATH.read_text(
            encoding="utf-8",
        )
        cls.key_frame_source = _KOTLIN_MAIN_KEY_FRAME_PATH.read_text(encoding="utf-8")
        cls.key_render_spec_source = _KOTLIN_KEY_RENDER_SPEC_PATH.read_text(
            encoding="utf-8",
        )
        cls.key_render_painter_source = _KOTLIN_KEY_RENDER_PAINTER_PATH.read_text(
            encoding="utf-8",
        )
        cls.softkey_painter_source = _KOTLIN_SOFTKEY_PAINTER_PATH.read_text(
            encoding="utf-8",
        )
        cls.softkey_marks_source = _KOTLIN_SOFTKEY_MARKS_PATH.read_text(
            encoding="utf-8",
        )
        cls.key_view: dict[str, float] = parse_kotlin_const_values_from_paths(
            [
                _KOTLIN_GEOMETRY_PATH,
                _KOTLIN_KEYPAD_POLICY_PATH,
                _KOTLIN_KEY_VISUAL_POLICY_PATH,
                _KOTLIN_KEY_VIEW_PATH,
            ],
        )
        cls.geometry: dict[str, float] = parse_kotlin_const_values_from_paths(
            [_KOTLIN_GEOMETRY_PATH],
        )

    def test_non_softkey_view_height_matches_rebased_contract(self) -> None:
        """Keep the non-softkey view height aligned with the rebased contract."""
        non_softkey_view = _require_mapping(
            self.payload["non_softkey_view"],
            name="non_softkey_view",
        )
        assert self.geometry["NON_SOFTKEY_VIEW_HEIGHT"] == pytest.approx(
            _require_number(
                non_softkey_view["reference_height"],
                name="non_softkey_view.reference_height",
            ),
            abs=TOLERANCE,
        )

    def test_label_constants_match_reference_canvas_rebase(self) -> None:
        """Keep the Kotlin label constants aligned with the rebased Python payload."""
        expected = _require_mapping(
            self.payload["label_constants"],
            name="label_constants",
        )
        for name, value in expected.items():
            assert self.key_view[name] == pytest.approx(
                _require_number(value, name=f"label_constants.{name}"),
                abs=TOLERANCE,
            )

    def test_label_layers_explicitly_cover_first_through_fourth_labels(self) -> None:
        """Keep all four Android label tiers explicit in the Python contract."""
        if self.payload.get("contract_domain") != "android_app":
            message = "Expected contract_domain to be 'android_app'"
            raise AssertionError(message)

        label_layers = _require_mapping(
            self.payload["label_layers"],
            name="label_layers",
        )
        first_label = _require_mapping(
            label_layers["first_label_primary"],
            name="label_layers.first_label_primary",
        )
        primary_text_sizes = _require_mapping(
            first_label["text_sizes"],
            name="label_layers.first_label_primary.text_sizes",
        )
        assert self.key_view["DEFAULT_PRIMARY_LEGEND_TEXT_SIZE"] == pytest.approx(
            _require_number(
                primary_text_sizes["default"],
                name="label_layers.first_label_primary.text_sizes.default",
            ),
            abs=TOLERANCE,
        )
        assert self.key_view["NUMERIC_PRIMARY_LEGEND_TEXT_SIZE"] == pytest.approx(
            _require_number(
                primary_text_sizes["numeric"],
                name="label_layers.first_label_primary.text_sizes.numeric",
            ),
            abs=TOLERANCE,
        )
        assert self.key_view["SHIFT_STYLE_PRIMARY_LEGEND_TEXT_SIZE"] == pytest.approx(
            _require_number(
                primary_text_sizes["shifted"],
                name="label_layers.first_label_primary.text_sizes.shifted",
            ),
            abs=TOLERANCE,
        )
        assert self.key_view["PRIMARY_LEGEND_HORIZONTAL_PADDING"] == pytest.approx(
            _require_number(
                first_label["horizontal_padding"],
                name="label_layers.first_label_primary.horizontal_padding",
            ),
            abs=TOLERANCE,
        )

        for layer_name in ("second_label_f", "third_label_g"):
            layer = _require_mapping(
                label_layers[layer_name],
                name=f"label_layers.{layer_name}",
            )
            assert self.key_view["TOP_F_G_LABEL_TEXT_SIZE"] == pytest.approx(
                _require_number(
                    layer["text_size"],
                    name=f"label_layers.{layer_name}.text_size",
                ),
                abs=TOLERANCE,
            )
            assert self.key_view["TOP_F_G_LABEL_HORIZONTAL_GAP"] == pytest.approx(
                _require_number(
                    layer["shared_group_horizontal_gap"],
                    name=f"label_layers.{layer_name}.shared_group_horizontal_gap",
                ),
                abs=TOLERANCE,
            )
            assert self.key_view["TOP_F_G_LABEL_VERTICAL_LIFT"] == pytest.approx(
                _require_number(
                    layer["vertical_lift"],
                    name=f"label_layers.{layer_name}.vertical_lift",
                ),
                abs=TOLERANCE,
            )

        fourth_label = _require_mapping(
            label_layers["fourth_label_right_side"],
            name="label_layers.fourth_label_right_side",
        )
        assert self.key_view["FOURTH_LABEL_TEXT_SIZE"] == pytest.approx(
            _require_number(
                fourth_label["text_size"],
                name="label_layers.fourth_label_right_side.text_size",
            ),
            abs=TOLERANCE,
        )
        assert self.key_view[
            "STANDARD_KEY_FOURTH_LABEL_STRIP_WIDTH_FRACTION"
        ] == pytest.approx(
            _require_number(
                fourth_label["standard_key_strip_width_fraction"],
                name=(
                    "label_layers.fourth_label_right_side."
                    "standard_key_strip_width_fraction"
                ),
            ),
            abs=TOLERANCE,
        )
        assert self.key_view[
            "MATRIX_KEY_FOURTH_LABEL_STRIP_WIDTH_FRACTION"
        ] == pytest.approx(
            _require_number(
                fourth_label["matrix_key_strip_width_fraction"],
                name=(
                    "label_layers.fourth_label_right_side."
                    "matrix_key_strip_width_fraction"
                ),
            ),
            abs=TOLERANCE,
        )

    def test_surface_constants_match_reference_canvas_rebase(self) -> None:
        """Keep the Kotlin key-surface constants aligned with the Python payload."""
        expected = _require_mapping(
            self.payload["surface_constants"],
            name="surface_constants",
        )
        for name, value in expected.items():
            assert self.key_view[name] == pytest.approx(
                _require_number(value, name=f"surface_constants.{name}"),
                abs=TOLERANCE,
            )

    def test_ratio_constants_match_derived_contract(self) -> None:
        """Keep the Kotlin ratio constants aligned with the derived payload."""
        expected = _require_mapping(
            self.payload["ratio_constants"],
            name="ratio_constants",
        )
        for name, value in expected.items():
            assert self.key_view[name] == pytest.approx(
                _require_number(value, name=f"ratio_constants.{name}"),
                abs=TOLERANCE,
            )

    def test_label_layer_anchors_are_explicit(self) -> None:
        """Keep the JSON-backed label-layer anchors explicit and stable."""
        label_layers = _require_mapping(
            self.payload["label_layers"],
            name="label_layers",
        )
        first_label = _require_mapping(
            label_layers["first_label_primary"],
            name="label_layers.first_label_primary",
        )
        second_label = _require_mapping(
            label_layers["second_label_f"],
            name="label_layers.second_label_f",
        )
        third_label = _require_mapping(
            label_layers["third_label_g"],
            name="label_layers.third_label_g",
        )
        fourth_label = _require_mapping(
            label_layers["fourth_label_right_side"],
            name="label_layers.fourth_label_right_side",
        )

        assert first_label["horizontal_anchor"] == "main_key_body_center", (
            "label_layers.first_label_primary.horizontal_anchor"
        )
        assert first_label["vertical_anchor"] == "main_key_body_center", (
            "label_layers.first_label_primary.vertical_anchor"
        )
        assert second_label["horizontal_anchor"] == "shared_top_label_group", (
            "label_layers.second_label_f.horizontal_anchor"
        )
        assert third_label["horizontal_anchor"] == "shared_top_label_group", (
            "label_layers.third_label_g.horizontal_anchor"
        )
        assert fourth_label["horizontal_anchor"] == "main_key_body_right", (
            "label_layers.fourth_label_right_side.horizontal_anchor"
        )
        assert fourth_label["vertical_anchor"] == "main_key_body_top", (
            "label_layers.fourth_label_right_side.vertical_anchor"
        )

    def test_primary_and_top_label_position_formulas_match_contract(self) -> None:
        """Keep the spec-first main-key formulas aligned with the contract."""
        render_spec_shapes = _require_mapping(
            self.payload["render_spec_shapes"],
            name="render_spec_shapes",
        )
        main_key = _require_mapping(
            render_spec_shapes["main_key"],
            name="render_spec_shapes.main_key",
        )
        primary_anchor = _require_mapping(
            main_key["primary_anchor"],
            name="render_spec_shapes.main_key.primary_anchor",
        )
        top_label_group = _require_mapping(
            main_key["top_label_group"],
            name="render_spec_shapes.main_key.top_label_group",
        )

        assert primary_anchor["horizontal_anchor"] == "main_key_body_center", (
            "render_spec_shapes.main_key.primary_anchor.horizontal_anchor"
        )
        assert primary_anchor["vertical_anchor"] == "main_key_body_center", (
            "render_spec_shapes.main_key.primary_anchor.vertical_anchor"
        )
        assert (
            "fun build(input: MainKeySpecInput): KeyRenderSpec?"
            in self.spec_builder_source
        ), "main-key render-spec builder"
        assert "x = bodyBounds.centerX" in self.spec_builder_source, (
            "primary-label spec X anchor formula"
        )
        assert "y = bodyBounds.centerY" in self.spec_builder_source, (
            "primary-label spec Y anchor formula"
        )

        group_left_formula = (
            "val groupLeft = bodyBounds.centerX - groupWidth / 2f + "
            "input.placement.centerShift"
        )
        assert group_left_formula in self.spec_builder_source, (
            "top-label group-left formula"
        )
        assert (
            top_label_group["group_formula"]
            == "body_center_minus_half_group_width_plus_center_shift"
        ), "render_spec_shapes.main_key.top_label_group.group_formula"

        top_label_translation = (
            "val topLabelTranslationY = "
            "-R47LabelLayoutPolicy.TOP_F_G_LABEL_VERTICAL_LIFT * cellScale"
        )
        assert top_label_translation in self.spec_builder_source, (
            "top-label baseline formula"
        )
        assert (
            top_label_group["baseline_formula"]
            == "negative_vertical_lift_plus_reference_bottom_offset"
        ), "render_spec_shapes.main_key.top_label_group.baseline_formula"
        assert "TopLabelGroupSpec(" in self.spec_builder_source, (
            "top-label render-spec type"
        )
        assert (
            "R47LabelLayoutPolicy.PRIMARY_LEGEND_HORIZONTAL_PADDING"
            in self.key_frame_source
        ), "primary-label horizontal padding formula"

    def test_main_key_body_layout_matches_contract(self) -> None:
        """Keep the left-anchored main-key button layout explicit in the contract."""
        render_spec_shapes = _require_mapping(
            self.payload["render_spec_shapes"],
            name="render_spec_shapes",
        )
        main_key = _require_mapping(
            render_spec_shapes["main_key"],
            name="render_spec_shapes.main_key",
        )
        body_layout = _require_mapping(
            main_key["body_layout"],
            name="render_spec_shapes.main_key.body_layout",
        )

        assert body_layout["slot_start_anchor"] == "parent_start", (
            "render_spec_shapes.main_key.body_layout.slot_start_anchor"
        )
        assert body_layout["slot_end_anchor"] == "parent_end", (
            "render_spec_shapes.main_key.body_layout.slot_end_anchor"
        )
        assert (
            body_layout["width_formula"] == "one_minus_family_right_strip_fraction"
        ), "render_spec_shapes.main_key.body_layout.width_formula"
        assert _require_number(
            body_layout["height_ratio"],
            name="render_spec_shapes.main_key.body_layout.height_ratio",
        ) == pytest.approx(
            self.key_view["MAIN_KEY_BODY_HEIGHT_FRACTION_OF_VIEW"], abs=TOLERANCE
        )
        assert _require_number(
            body_layout["horizontal_bias"],
            name="render_spec_shapes.main_key.body_layout.horizontal_bias",
        ) == pytest.approx(0.0, abs=TOLERANCE)
        assert _require_number(
            body_layout["vertical_bias"],
            name="render_spec_shapes.main_key.body_layout.vertical_bias",
        ) == pytest.approx(0.0, abs=TOLERANCE)

        # The key computes its body from its own top-left corner, and its frame
        # the painted body inside it: start-anchored
        # with zero bias on both axes, the strip formula's width, the ratio's
        # height, each rounded to the nearest pixel.
        assert (
            "bodyWidthFraction = (1f - letterRatio).coerceIn(0f, 1f)"
            in self.key_view_source
        ), "main-key body width formula"
        assert "(bodyWidthFraction * width + 0.5f).toInt()" in self.key_view_source, (
            "main-key body width"
        )
        assert (
            "(R47KeySurfacePolicy.MAIN_KEY_BODY_HEIGHT_FRACTION_OF_VIEW * height "
            "+ 0.5f).toInt()"
        ) in self.key_view_source, "main-key body height ratio"
        assert (
            "(inset - halfWidthBonus).coerceAtLeast(inset)," in self.key_frame_source
        ), "main-key body at the start edge"

    def test_fourth_label_position_formula_match_contract(self) -> None:
        """Keep the fourth-label anchor formulas aligned with the spec contract."""
        render_spec_shapes = _require_mapping(
            self.payload["render_spec_shapes"],
            name="render_spec_shapes",
        )
        main_key = _require_mapping(
            render_spec_shapes["main_key"],
            name="render_spec_shapes.main_key",
        )
        fourth_label = _require_mapping(
            main_key["fourth_label_anchor"],
            name="render_spec_shapes.main_key.fourth_label_anchor",
        )
        assert fourth_label["horizontal_anchor"] == "main_key_body_right_plus_offset", (
            "render_spec_shapes.main_key.fourth_label_anchor.horizontal_anchor"
        )
        assert fourth_label["vertical_anchor"] == "main_key_body_top_offset", (
            "render_spec_shapes.main_key.fourth_label_anchor.vertical_anchor"
        )
        assert "bodyBounds.right +" in self.spec_builder_source, (
            "fourth-label horizontal anchor formula"
        )
        assert (
            "R47LabelLayoutPolicy.FOURTH_LABEL_X_OFFSET_FROM_MAIN_KEY_BODY_RIGHT"
            in self.spec_builder_source
        ), "fourth-label X offset formula"
        assert (
            "R47LabelLayoutPolicy.FOURTH_LABEL_Y_OFFSET_FROM_MAIN_KEY_BODY_TOP"
            in self.spec_builder_source
        ), "fourth-label Y offset formula"

    def test_render_spec_types_are_explicit(self) -> None:
        """Keep the shared render-spec vocabulary explicit in Kotlin."""
        render_spec_shapes = _require_mapping(
            self.payload["render_spec_shapes"],
            name="render_spec_shapes",
        )
        shared_types = _require_mapping(
            render_spec_shapes["shared_types"],
            name="render_spec_shapes.shared_types",
        )
        for class_name in shared_types.values():
            assert f"class {class_name}" in self.key_render_spec_source, (
                f"shared render-spec type {class_name}"
            )

    def test_shared_painter_stage_remains_explicit(self) -> None:
        """Keep common chrome and line rendering behind the shared painter API."""
        assert "internal object KeyRenderPainter" in self.key_render_painter_source, (
            "shared key render painter type"
        )
        assert "fun drawChrome(" in self.key_render_painter_source, (
            "shared chrome painter entrypoint"
        )
        assert "fun drawLine(" in self.key_render_painter_source, (
            "shared line painter entrypoint"
        )
        assert "KeyRenderPainter.drawChrome(" in self.key_view_source, (
            "main-key shared chrome painter usage"
        )
        assert "KeyRenderPainter.drawChrome(" in self.softkey_painter_source, (
            "softkey shared chrome painter usage"
        )
        assert (
            "KeyRenderPainter.drawLine(canvas, preview, softkeyDecorPaint)"
            in self.softkey_painter_source
        ), "softkey preview shared line painter usage"
        assert "strikePaint = softkeyDecorPaint" in self.softkey_painter_source, (
            "softkey strike paint handed to SoftkeyMarks"
        )
        assert (
            "KeyRenderPainter.drawLine(canvas, it, strikePaint)"
            in self.softkey_marks_source
        ), "softkey strike shared line painter usage"

    def test_softkey_render_spec_shapes_match_contract(self) -> None:
        """Keep the softkey spec builder aligned with the JSON-backed shape data."""
        render_spec_shapes = _require_mapping(
            self.payload["render_spec_shapes"],
            name="render_spec_shapes",
        )
        softkey = _require_mapping(
            render_spec_shapes["softkey"],
            name="render_spec_shapes.softkey",
        )
        overlay = _require_mapping(
            softkey["overlay"],
            name="render_spec_shapes.softkey.overlay",
        )
        preview_line = _require_mapping(
            softkey["preview_line"],
            name="render_spec_shapes.softkey.preview_line",
        )

        assert "internal fun buildRenderSpec(" in self.softkey_painter_source, (
            "softkey render-spec builder"
        )
        assert "SoftkeyGeometrySpec(" in self.softkey_painter_source, (
            "softkey geometry spec"
        )
        assert self.key_view["SOFTKEY_OVERLAY_CENTER_RIGHT_INSET"] == pytest.approx(
            _require_number(
                overlay["center_right_inset"],
                name="render_spec_shapes.softkey.overlay.center_right_inset",
            ),
            abs=TOLERANCE,
        )
        assert self.key_view["SOFTKEY_OVERLAY_CENTER_BOTTOM_INSET"] == pytest.approx(
            _require_number(
                overlay["center_bottom_inset"],
                name="render_spec_shapes.softkey.overlay.center_bottom_inset",
            ),
            abs=TOLERANCE,
        )
        assert self.key_view["SOFTKEY_PREVIEW_LINE_SIDE_INSET"] == pytest.approx(
            _require_number(
                preview_line["side_inset"],
                name="render_spec_shapes.softkey.preview_line.side_inset",
            ),
            abs=TOLERANCE,
        )
        assert self.key_view["SOFTKEY_PREVIEW_LINE_BOTTOM_INSET"] == pytest.approx(
            _require_number(
                preview_line["bottom_inset"],
                name="render_spec_shapes.softkey.preview_line.bottom_inset",
            ),
            abs=TOLERANCE,
        )


if __name__ == "__main__":
    unittest.main()
